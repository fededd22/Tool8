package com.example.data

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11n
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import com.reandroid.apk.ApkModule
import com.reandroid.archive.ByteInputSource
import com.reandroid.archive.InputSource
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlElement

object LocalDexPatcher {

    private const val HELPER_METHOD_NAME = "apkpatcher_showMoonTag"
    private const val ATTR_TARGET_ACTIVITY = 0x01010202
    private const val DEFAULT_MESSAGE = "by moon"

    fun hasPairipDexClasses(module: ApkModule): Boolean {
        val dexSources = listDexSources(module)
        for (dexSource in dexSources) {
            val found = runCatching {
                val dexBytes = dexSource.openStream().use { it.readBytes() }
                val dexFile = DexBackedDexFile(null, dexBytes)
                dexFile.classes.any { cls ->
                    cls.type.startsWith("Lcom/pairip/")
                }
            }.getOrDefault(false)
            if (found) return true
        }
        return false
    }

    fun injectLauncherToast(
        module: ApkModule,
        manifest: AndroidManifestBlock,
        message: String = DEFAULT_MESSAGE,
        onLog: (String) -> Unit
    ): Boolean {
        val launcherClass = resolveLauncherActivityClass(manifest)
        if (launcherClass.isNullOrBlank()) {
            onLog("[Moon] Could not locate launcher Activity in AndroidManifest.xml — skipping Toast injection.")
            return false
        }
        val launcherDescriptor = "L${launcherClass.replace('.', '/')};"
        onLog("[Moon] Target launcher Activity: $launcherClass")

        val dexSources = listDexSources(module)
        if (dexSources.isEmpty()) {
            onLog("[Moon] No classes*.dex files found in APK.")
            return false
        }

        // نحمّل كل ملفات dex دفعة واحدة ونبني فهرساً (اسم الصنف → الصنف + رقم ملفه)،
        // لأن الصنف الأب (super) في تطبيق متعدد dex قد يقع في ملف مختلف تماماً.
        val dexFiles = dexSources.map { src -> DexBackedDexFile(null, src.openStream().use { it.readBytes() }) }
        val classIndex = HashMap<String, Pair<ClassDef, Int>>()
        for ((idx, dexFile) in dexFiles.withIndex()) {
            for (cls in dexFile.classes) {
                classIndex[cls.type] = cls to idx
            }
        }

        // نتتبّع سلسلة الوراثة (.super) حتى نجد onCreate حقيقية بجسم كود، بدل
        // إنشاء override جديد من الصفر. بعض التطبيقات (خصوصاً المُحسَّنة بـ R8)
        // تضع صفة final على onCreate الموروثة، فإنشاء override جديد لها يُفشل
        // التحقق من الكود (VerifyError) ويُغلق التطبيق فوراً عند فتحه — وهذا بالضبط
        // ما كان يحدث سابقاً. لا نُنشئ onCreate جديدة إطلاقاً بعد الآن.
        var currentType = launcherDescriptor
        val visited = HashSet<String>()
        var hops = 0

        while (hops++ < 20) {
            if (!visited.add(currentType)) break

            val entry = classIndex[currentType]
            if (entry == null) {
                onLog("[Moon] Could not find '$currentType' inside the app's DEX files (reached a platform/library class outside the app) — skipping Toast injection.")
                return false
            }
            val (cls, dexIdx) = entry
            val vMethods = cls.virtualMethods.toList()
            val existingOnCreate = vMethods.firstOrNull { isOnCreateBundleMethod(it) && it.implementation != null }

            if (existingOnCreate != null) {
                val dexSource = dexSources[dexIdx]
                onLog("[Moon] Found concrete onCreate(Bundle) in $currentType (${dexSource.name}) — injecting \"$message\" Toast…")

                val helperRef = ImmutableMethodReference(
                    currentType, HELPER_METHOD_NAME, listOf("Landroid/content/Context;"), "V"
                )
                val helperMethod = buildMoonHelperMethod(currentType, message)

                val directMethods = cls.directMethods
                    .filterNot { it.name == HELPER_METHOD_NAME }
                    .map { ImmutableMethod.of(it) }
                    .toMutableList()
                directMethods.add(helperMethod)

                val virtualMethods = vMethods.map { m ->
                    if (isOnCreateBundleMethod(m) && m.implementation != null) {
                        patchExistingOnCreate(m, helperRef, onLog)
                    } else {
                        ImmutableMethod.of(m)
                    }
                }

                val patchedClass = ImmutableClassDef(
                    cls.type,
                    cls.accessFlags,
                    cls.superclass,
                    cls.interfaces,
                    cls.sourceFile,
                    cls.annotations,
                    cls.staticFields,
                    cls.instanceFields,
                    directMethods,
                    virtualMethods
                )

                val dexFile = dexFiles[dexIdx]
                val pool = DexPool(dexFile.opcodes)
                for (c in dexFile.classes) {
                    pool.internClass(if (c.type == currentType) patchedClass else c)
                }
                val dataStore = MemoryDataStore()
                pool.writeTo(dataStore)

                val newSource = ByteInputSource(dataStore.data, dexSource.name).apply {
                    copyAttributes(dexSource)
                }
                module.zipEntryMap.remove(dexSource.name)
                module.zipEntryMap.add(newSource)
                onLog("[Moon] Injected \"$message\" Toast into ${dexSource.name} ✔")
                return true
            }

            val superType = cls.superclass
            if (superType == null) {
                onLog("[Moon] '$currentType' has no superclass and no onCreate(Bundle) — skipping Toast injection.")
                return false
            }
            currentType = superType
        }

        onLog("[Moon] Could not find a concrete onCreate(Bundle) anywhere in the superclass chain — skipping Toast injection.")
        return false
    }

    private fun listDexSources(module: ApkModule): List<InputSource> {
        return module.zipEntryMap.listInputSources()
            .filter { src ->
                val name = src.name
                !name.contains('/') &&
                    name.startsWith("classes", ignoreCase = true) &&
                    name.endsWith(".dex", ignoreCase = true)
            }
            .sortedBy { InputSource.getDexNumber(it.name) }
    }

    private fun resolveLauncherActivityClass(manifest: AndroidManifestBlock): String? {
        val pkgName = manifest.packageName?.trim().orEmpty()
        val appEl = manifest.applicationElement ?: return manifest.mainActivityClassName?.let {
            resolveFullClassName(pkgName, it)
        }

        val candidates = mutableListOf<Pair<Int, String>>()
        val children = appEl.getElements()
        while (children.hasNext()) {
            val el = children.next()
            val tag = el.name ?: continue
            if (tag != "activity" && tag != "activity-alias") continue

            val enabledAttr = el.searchAttributeByResourceId(0x0101000e) ?: el.searchAttributeByName("enabled")
            val isExplicitlyDisabled = enabledAttr?.valueAsString.equals("false", ignoreCase = true)

            var hasMain = false
            var hasLauncher = false
            val filters = el.getElements("intent-filter")
            while (filters.hasNext()) {
                val filter = filters.next()
                var fMain = false
                var fLauncher = false
                val actions = filter.getElements("action")
                while (actions.hasNext()) {
                    val actName = readAttrString(actions.next(), 0x01010003, "name")
                    if (actName == "android.intent.action.MAIN") fMain = true
                }
                val categories = filter.getElements("category")
                while (categories.hasNext()) {
                    val catName = readAttrString(categories.next(), 0x01010003, "name")
                    if (catName == "android.intent.category.LAUNCHER" ||
                        catName == "android.intent.category.LEANBACK_LAUNCHER"
                    ) {
                        fLauncher = true
                    }
                }
                if (fMain) hasMain = true
                if (fMain && fLauncher) {
                    hasLauncher = true
                    break
                }
            }

            if (!hasMain) continue
            val rawTarget = if (tag == "activity-alias") {
                readAttrString(el, ATTR_TARGET_ACTIVITY, "targetActivity")
                    ?: readAttrString(el, 0x01010003, "name")
            } else {
                readAttrString(el, 0x01010003, "name")
            }
            if (rawTarget.isNullOrBlank()) continue
            val fullClass = resolveFullClassName(pkgName, rawTarget)
            val score = (if (hasLauncher) 10 else 1) + (if (!isExplicitlyDisabled) 2 else 0)
            candidates.add(score to fullClass)
        }

        val best = candidates.maxByOrNull { it.first }?.second
        if (!best.isNullOrBlank()) return best

        val fallback = manifest.mainActivityClassName
        return if (!fallback.isNullOrBlank()) resolveFullClassName(pkgName, fallback) else null
    }

    private fun readAttrString(el: ResXmlElement, resId: Int, name: String): String? {
        return el.searchAttributeByResourceId(resId)?.valueAsString
            ?: el.searchAttributeByName(name)?.valueAsString
    }

    private fun resolveFullClassName(pkgName: String, rawName: String): String {
        val trimmed = rawName.trim()
        return when {
            trimmed.startsWith(".") && pkgName.isNotBlank() -> pkgName + trimmed
            !trimmed.contains(".") && pkgName.isNotBlank() -> "$pkgName.$trimmed"
            else -> trimmed
        }
    }

    private fun isOnCreateBundleMethod(method: Method): Boolean {
        return method.name == "onCreate" &&
            method.returnType == "V" &&
            method.parameterTypes.map { it.toString() } == listOf("Landroid/os/Bundle;")
    }

    private fun buildMoonHelperMethod(
        definingClass: String,
        message: String
    ): ImmutableMethod {
        val makeTextRef = ImmutableMethodReference(
            "Landroid/widget/Toast;",
            "makeText",
            listOf("Landroid/content/Context;", "Ljava/lang/CharSequence;", "I"),
            "Landroid/widget/Toast;"
        )
        val showRef = ImmutableMethodReference(
            "Landroid/widget/Toast;",
            "show",
            emptyList<String>(),
            "V"
        )
        // Registers: v0 (local), v1 (local), v2 (p0 = Context)
        val impl = MutableMethodImplementation(3)
        impl.addInstruction(
            BuilderInstruction21c(
                Opcode.CONST_STRING,
                0,
                ImmutableStringReference(message)
            )
        )
        impl.addInstruction(
            BuilderInstruction11n(
                Opcode.CONST_4,
                1,
                1 // Toast.LENGTH_LONG
            )
        )
        impl.addInstruction(
            BuilderInstruction35c(
                Opcode.INVOKE_STATIC,
                3,
                2, 0, 1, 0, 0,
                makeTextRef
            )
        )
        impl.addInstruction(
            BuilderInstruction11x(
                Opcode.MOVE_RESULT_OBJECT,
                0
            )
        )
        impl.addInstruction(
            BuilderInstruction35c(
                Opcode.INVOKE_VIRTUAL,
                1,
                0, 0, 0, 0, 0,
                showRef
            )
        )
        impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
        // Catch-all safety handler so Toast issues can never crash the host Activity
        impl.addInstruction(BuilderInstruction11x(Opcode.MOVE_EXCEPTION, 0))
        impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))

        val tryStart = impl.newLabelForIndex(0)
        val tryEnd = impl.newLabelForIndex(5)
        val catchHandler = impl.newLabelForIndex(6)
        impl.addCatch(tryStart, tryEnd, catchHandler)

        return ImmutableMethod(
            definingClass,
            HELPER_METHOD_NAME,
            listOf(ImmutableMethodParameter("Landroid/content/Context;", null, "ctx")),
            "V",
            AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
            null,
            null,
            ImmutableMethodImplementation.of(impl)
        )
    }

    private fun patchExistingOnCreate(
        method: Method,
        helperRef: ImmutableMethodReference,
        onLog: (String) -> Unit
    ): ImmutableMethod {
        val origImpl = method.implementation ?: return ImmutableMethod.of(method)
        val mutable = MutableMethodImplementation(origImpl)
        val existingInstructions = mutable.instructions

        val alreadyHooked = existingInstructions.any { instr ->
            val ref = (instr as? ReferenceInstruction)?.reference as? MethodReference
            ref?.name == HELPER_METHOD_NAME && ref.definingClass == helperRef.definingClass
        }
        if (alreadyHooked) {
            onLog("[Moon] onCreate(Bundle) already hooked; preserving existing call.")
            return ImmutableMethod.of(method)
        }

        // Find invoke-super ...->onCreate(Landroid/os/Bundle;)V so `this` is guaranteed intact
        var insertIndex = 0
        var thisReg = (origImpl.registerCount - 2).coerceAtLeast(0)

        for (i in existingInstructions.indices) {
            val instr: Instruction = existingInstructions[i]
            val opcode = instr.opcode
            if (opcode == Opcode.INVOKE_SUPER || opcode == Opcode.INVOKE_SUPER_RANGE) {
                val ref = (instr as? ReferenceInstruction)?.reference as? MethodReference
                if (ref?.name == "onCreate") {
                    insertIndex = i + 1
                    thisReg = when (instr) {
                        is FiveRegisterInstruction -> instr.registerC
                        is RegisterRangeInstruction -> instr.startRegister
                        else -> thisReg
                    }
                    break
                }
            }
        }

        val invokeHelper = if (thisReg <= 15) {
            BuilderInstruction35c(
                Opcode.INVOKE_STATIC,
                1,
                thisReg, 0, 0, 0, 0,
                helperRef
            )
        } else {
            BuilderInstruction3rc(
                Opcode.INVOKE_STATIC_RANGE,
                thisReg,
                1,
                helperRef
            )
        }
        mutable.addInstruction(insertIndex, invokeHelper)

        return ImmutableMethod(
            method.definingClass,
            method.name,
            method.parameters,
            method.returnType,
            method.accessFlags,
            method.annotations,
            method.hiddenApiRestrictions,
            ImmutableMethodImplementation.of(mutable)
        )
    }

    // ---------------- Pairip License-Check Bypass ----------------
    // يحيّد فحص الترخيص بدل الاكتفاء بتحذير المستخدم فقط: يستبدل جسم الدالتين
    // المسؤولتين عن فحص ترخيص Play (initializeLicenseCheck و processResponse)
    // بجسم فارغ يعود فوراً (return-void)، فلا تُستدعى شاشة "احصل عليه من Play"
    // أو إغلاق التطبيق بسبب هذا الفحص تحديداً. هذا لا يتجاوز Play Integrity
    // الحقيقي (SafetyNet/Integrity API) على مستوى النظام، فقط فحص الترخيص
    // الخاص بمكتبة Pairip نفسها داخل كود التطبيق.
    fun disablePairipLicenseCheck(module: ApkModule, onLog: (String) -> Unit): Boolean {
        val dexSources = listDexSources(module)
        var patchedAny = false

        for (dexSource in dexSources) {
            val dexBytes = dexSource.openStream().use { it.readBytes() }
            val dexFile = DexBackedDexFile(null, dexBytes)

            val targetTypes = dexFile.classes
                .filter { cls ->
                    cls.type.startsWith("Lcom/pairip/") &&
                        (cls.directMethods.any { isPairipLicenseMethod(it) } ||
                            cls.virtualMethods.any { isPairipLicenseMethod(it) })
                }
                .map { it.type }
                .toSet()

            if (targetTypes.isEmpty()) continue

            onLog("[Pairip] Neutralizing license check in: ${targetTypes.joinToString()} (${dexSource.name})")

            val pool = DexPool(dexFile.opcodes)
            for (cls in dexFile.classes) {
                pool.internClass(if (cls.type in targetTypes) neutralizeLicenseClass(cls) else cls)
            }
            val dataStore = MemoryDataStore()
            pool.writeTo(dataStore)

            val newSource = ByteInputSource(dataStore.data, dexSource.name).apply {
                copyAttributes(dexSource)
            }
            module.zipEntryMap.remove(dexSource.name)
            module.zipEntryMap.add(newSource)
            patchedAny = true
        }

        if (!patchedAny) {
            onLog("[Pairip] No com.pairip license-check methods found to neutralize.")
        } else {
            onLog("[Pairip] License check neutralized ✔ (Play Integrity attestation itself is not bypassed)")
        }
        return patchedAny
    }

    // ---------------- RootBeer Native Root-Detection Bypass ----------------
    // مكتبة RootBeer (com.scottyab.rootbeer) مفتوحة المصدر وموثَّقة، تُستخدم
    // لكشف أجهزة الـ Root. فحصها الحقيقي (checkForRoot) دالة native منفَّذة في
    // libtoolChecker.so، فلا جسم Java لها لتعديله. الحل: تحويلها من دالة أصلية
    // إلى دالة Java عادية تُرجع دائماً 0 (لا يوجد Root)، مهما كان الكود المموَّه
    // الذي يستدعيها، دون الحاجة لإيجاده أو لمس الملف الثنائي إطلاقاً.
    fun disableRootBeerNativeCheck(module: ApkModule, onLog: (String) -> Unit): Boolean {
        val dexSources = listDexSources(module)
        var patchedAny = false

        for (dexSource in dexSources) {
            val dexBytes = dexSource.openStream().use { it.readBytes() }
            val dexFile = DexBackedDexFile(null, dexBytes)

            val target = dexFile.classes.firstOrNull { cls ->
                cls.type == "Lcom/scottyab/rootbeer/RootBeerNative;" &&
                    cls.virtualMethods.any { it.name == "checkForRoot" }
            } ?: continue

            onLog("[RootBeer] Neutralizing native root check in ${target.type} (${dexSource.name})")

            val pool = DexPool(dexFile.opcodes)
            for (cls in dexFile.classes) {
                pool.internClass(if (cls.type == target.type) neutralizeRootBeerClass(cls) else cls)
            }
            val dataStore = MemoryDataStore()
            pool.writeTo(dataStore)

            val newSource = ByteInputSource(dataStore.data, dexSource.name).apply {
                copyAttributes(dexSource)
            }
            module.zipEntryMap.remove(dexSource.name)
            module.zipEntryMap.add(newSource)
            patchedAny = true
        }

        if (patchedAny) {
            onLog("[RootBeer] checkForRoot() now always returns 0 (not rooted) ✔")
        }
        return patchedAny
    }

    private fun neutralizeRootBeerClass(cls: ClassDef): ClassDef {
        fun neuter(method: Method): ImmutableMethod {
            if (method.name != "checkForRoot") return ImmutableMethod.of(method)

            // نزيل صفة native ونعطيها جسماً حقيقياً: سجل محلي واحد جديد (v0) يحمل
            // القيمة 0 ثم نُعيدها. لا نلمس سجلات المعاملات الأصلية إطلاقاً.
            val isStatic = AccessFlags.STATIC.isSet(method.accessFlags)
            val insSize = method.parameters.size + if (isStatic) 0 else 1
            val impl = MutableMethodImplementation(insSize + 1)
            impl.addInstruction(BuilderInstruction11n(Opcode.CONST_4, 0, 0))
            impl.addInstruction(BuilderInstruction11x(Opcode.RETURN, 0))

            val newAccessFlags = method.accessFlags and AccessFlags.NATIVE.value.inv()

            return ImmutableMethod(
                method.definingClass,
                method.name,
                method.parameters,
                method.returnType,
                newAccessFlags,
                method.annotations,
                method.hiddenApiRestrictions,
                ImmutableMethodImplementation.of(impl)
            )
        }

        return ImmutableClassDef(
            cls.type,
            cls.accessFlags,
            cls.superclass,
            cls.interfaces,
            cls.sourceFile,
            cls.annotations,
            cls.staticFields,
            cls.instanceFields,
            cls.directMethods.map { neuter(it) },
            cls.virtualMethods.map { neuter(it) }
        )
    }

    private fun isPairipLicenseMethod(method: Method): Boolean =
        method.name == "initializeLicenseCheck" || method.name == "processResponse"

    private fun neutralizeLicenseClass(cls: ClassDef): ClassDef {
        fun neuter(method: Method): ImmutableMethod {
            if (!isPairipLicenseMethod(method)) return ImmutableMethod.of(method)

            val isStatic = AccessFlags.STATIC.isSet(method.accessFlags)
            val insSize = method.parameters.size + if (isStatic) 0 else 1
            val impl = MutableMethodImplementation(insSize)
            impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))

            return ImmutableMethod(
                method.definingClass,
                method.name,
                method.parameters,
                method.returnType,
                method.accessFlags,
                method.annotations,
                method.hiddenApiRestrictions,
                ImmutableMethodImplementation.of(impl)
            )
        }

        return ImmutableClassDef(
            cls.type,
            cls.accessFlags,
            cls.superclass,
            cls.interfaces,
            cls.sourceFile,
            cls.annotations,
            cls.staticFields,
            cls.instanceFields,
            cls.directMethods.map { neuter(it) },
            cls.virtualMethods.map { neuter(it) }
        )
    }
}
