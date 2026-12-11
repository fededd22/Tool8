package com.example.data

import android.content.Context
import com.android.apksig.ApkSigner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date

object LocalSigner {

    private const val KEYSTORE_NAME = "apkpatcher_local_signer.p12"
    private const val KEY_ALIAS = "apkpatcher"
    private val STORE_PASS = "apkpatcher".toCharArray()

    suspend fun signApk(
        context: Context,
        inputApk: File,
        outputApk: File,
        minSdk: Int = 24
    ) = withContext(Dispatchers.IO) {
        val (privateKey, certChain) = loadOrCreateKeystore(context)
        val signerConfig = ApkSigner.SignerConfig.Builder(
            "APKPATCHER",
            privateKey,
            certChain
        ).build()

        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(inputApk)
            .setOutputApk(outputApk)
            .setMinSdkVersion(minSdk.coerceIn(21, 35))
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
    }

    private fun loadOrCreateKeystore(context: Context): Pair<PrivateKey, List<X509Certificate>> {
        val ksFile = File(context.filesDir, KEYSTORE_NAME)
        val ks = KeyStore.getInstance("PKCS12")

        if (ksFile.exists()) {
            runCatching {
                FileInputStream(ksFile).use { ks.load(it, STORE_PASS) }
                val key = ks.getKey(KEY_ALIAS, STORE_PASS) as PrivateKey
                val chain = ks.getCertificateChain(KEY_ALIAS).mapNotNull { it as? X509Certificate }
                if (chain.isNotEmpty()) return key to chain
            }
        }

        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048, SecureRandom())
        val pair = keyGen.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 86_400_000L)
        val notAfter = Date(now + 25L * 365L * 86_400_000L)
        val issuer = X500Name("CN=ApkPatcher Local, O=ApkPatcher, C=US")
        val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)

        val certBuilder = JcaX509v3CertificateBuilder(
            issuer,
            serial,
            notBefore,
            notAfter,
            issuer,
            pair.public
        )
        val contentSigner = JcaContentSignerBuilder("SHA256withRSA").build(pair.private)
        val certHolder = certBuilder.build(contentSigner)
        val cert = JcaX509CertificateConverter().getCertificate(certHolder)

        ks.load(null, STORE_PASS)
        ks.setKeyEntry(KEY_ALIAS, pair.private, STORE_PASS, arrayOf(cert))
        FileOutputStream(ksFile).use { ks.store(it, STORE_PASS) }

        return pair.private to listOf(cert)
    }
}
