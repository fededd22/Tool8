package com.example.data

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore
import com.android.tools.smali.dexlib2.writer.pool.DexPool
import com.reandroid.apk.ApkModule
import com.reandroid.archive.ByteInputSource
import com.reandroid.archive.ZipEntryMap
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

class LocalDexPatcherTest {

    private fun buildMainActivityManifest(): AndroidManifestBlock {
        val block = AndroidManifestBlock.empty()
        block.packageName = "com.test.app"
        block.getOrCreateMainActivity(".MainActivity")
        block.refreshFull()
        return block
    }

    private fun buildAliasManifest(): AndroidManifestBlock {
        val block = AndroidManifestBlock.empty()
        block.packageName = "com.test.app"
        val app = block.orCreateApplicationElement
        val aliasEl = app.newElement("activity-alias")
        aliasEl.getOrCreateAndroidAttribute("name", 0x01010003).setValueAsString(".LauncherAlias")
        aliasEl.getOrCreateAndroidAttribute("targetActivity", 0x01010202).setValueAsString(".MainActivity")
        val filter = aliasEl.newElement("intent-filter")
        val action = filter.newElement("action")
        action.getOrCreateAndroidAttribute("name", 0x01010003).setValueAsString("android.intent.action.MAIN")
        val category = filter.newElement("category")
        category.getOrCreateAndroidAttribute("name", 0x01010003).setValueAsString("android.intent.category.LAUNCHER")
        block.refreshFull()
        return block
    }

    private fun buildTestDex(includeExistingOnCreate: Boolean): ByteArray {
        val virtualMethods = if (includeExistingOnCreate) {
            val impl = MutableMethodImplementation(2)
            impl.addInstruction(
                BuilderInstruction35c(
                    Opcode.INVOKE_SUPER,
                    2,
                    0, 1, 0, 0, 0,
                    ImmutableMethodReference(
                        "Landroid/app/Activity;",
                        "onCreate",
                        listOf("Landroid/os/Bundle;"),
                        "V"
                    )
                )
            )
            impl.addInstruction(BuilderInstruction10x(Opcode.RETURN_VOID))
            listOf(
                ImmutableMethod(
                    "Lcom/test/app/MainActivity;",
                    "onCreate",
                    listOf(ImmutableMethodParameter("Landroid/os/Bundle;", null, "savedInstanceState")),
                    "V",
                    AccessFlags.PROTECTED.value,
                    null,
                    null,
                    ImmutableMethodImplementation.of(impl)
                )
            )
        } else {
            emptyList()
        }

        val mainCls = ImmutableClassDef(
            "Lcom/test/app/MainActivity;",
            AccessFlags.PUBLIC.value,
            "Landroid/app/Activity;",
            emptyList(),
            "MainActivity.kt",
            emptySet(),
            emptyList(),
            emptyList(),
            emptyList(),
            virtualMethods
        )
        val pairipCls = ImmutableClassDef(
            "Lcom/pairip/application/Application;",
            AccessFlags.PUBLIC.value,
            "Landroid/app/Application;",
            emptyList(),
            null,
            emptySet(),
            emptyList(),
            emptyList(),
            emptyList(),
            emptyList()
        )
        val pool = DexPool(Opcodes.forApi(26))
        pool.internClass(mainCls)
        pool.internClass(pairipCls)
        val store = MemoryDataStore()
        pool.writeTo(store)
        return store.data
    }

    @Test
    fun injectLauncherToast_hooksExistingOnCreateAndAddsSafeTryCatch() {
        val manifest = buildMainActivityManifest()
        val module = ApkModule("test", ZipEntryMap())
        module.setManifest(manifest)
        module.zipEntryMap.add(ByteInputSource(buildTestDex(includeExistingOnCreate = true), "classes.dex"))

        val logs = mutableListOf<String>()
        val injected = LocalDexPatcher.injectLauncherToast(module, manifest, "by moon") { logs.add(it) }
        assertTrue("Expected injection to succeed: $logs", injected)
        assertTrue(LocalDexPatcher.hasPairipDexClasses(module))

        val patchedBytes = module.zipEntryMap.getInputSource("classes.dex").openStream().use { it.readBytes() }
        val patchedDex = DexBackedDexFile(null, patchedBytes)
        val cls = patchedDex.classes.first { it.type == "Lcom/test/app/MainActivity;" }

        val helper = cls.directMethods.firstOrNull { it.name == "apkpatcher_showMoonTag" }
        assertNotNull("Helper method should exist", helper)
        val helperImpl = helper!!.implementation!!
        assertTrue("Helper should wrap Toast in try/catch", helperImpl.tryBlocks.isNotEmpty())
        val hasMoonString = helperImpl.instructions.any { instr ->
            ((instr as? ReferenceInstruction)?.reference as? StringReference)?.string == "by moon"
        }
        assertTrue("Helper should contain 'by moon' string", hasMoonString)

        val onCreate = cls.virtualMethods.first { it.name == "onCreate" }
        val onCreateInstrs = onCreate.implementation!!.instructions.toList()
        val invokesHelper = onCreateInstrs.any { instr ->
            val ref = (instr as? ReferenceInstruction)?.reference as? MethodReference
            ref?.name == "apkpatcher_showMoonTag"
        }
        assertTrue("onCreate must call apkpatcher_showMoonTag", invokesHelper)
        assertEquals(Opcode.RETURN_VOID, onCreateInstrs.last().opcode)

        // Verify idempotency on second run
        val secondRun = LocalDexPatcher.injectLauncherToast(module, manifest, "by moon") { logs.add(it) }
        assertTrue(secondRun)
        val secondBytes = module.zipEntryMap.getInputSource("classes.dex").openStream().use { it.readBytes() }
        val secondDex = DexBackedDexFile(null, secondBytes)
        val secondOnCreate = secondDex.classes.first { it.type == "Lcom/test/app/MainActivity;" }
            .virtualMethods.first { it.name == "onCreate" }
        val callCount = secondOnCreate.implementation!!.instructions.count { instr ->
            val ref = (instr as? ReferenceInstruction)?.reference as? MethodReference
            ref?.name == "apkpatcher_showMoonTag"
        }
        assertEquals(1, callCount)
    }

    @Test
    fun injectLauncherToast_generatesSyntheticOnCreateAndResolvesAlias() {
        val manifest = buildAliasManifest()
        val module = ApkModule("test_alias", ZipEntryMap())
        module.setManifest(manifest)
        module.zipEntryMap.add(ByteInputSource(buildTestDex(includeExistingOnCreate = false), "classes.dex"))

        val injected = LocalDexPatcher.injectLauncherToast(module, manifest, "by moon") {}
        assertTrue(injected)

        val patchedBytes = module.zipEntryMap.getInputSource("classes.dex").openStream().use { it.readBytes() }
        val patchedDex = DexBackedDexFile(null, patchedBytes)
        val cls = patchedDex.classes.first { it.type == "Lcom/test/app/MainActivity;" }
        val onCreate = cls.virtualMethods.firstOrNull { it.name == "onCreate" }
        assertNotNull("Synthetic onCreate should be generated", onCreate)
        val instrs = onCreate!!.implementation!!.instructions.toList()
        assertEquals(Opcode.INVOKE_SUPER, instrs[0].opcode)
        assertEquals(Opcode.INVOKE_STATIC, instrs[1].opcode)
        assertEquals(Opcode.RETURN_VOID, instrs[2].opcode)
        assertFalse(cls.directMethods.none { it.name == "apkpatcher_showMoonTag" })
    }
}
