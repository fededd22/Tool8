package com.example.data

import android.content.Context
import android.net.Uri
import com.example.model.CertInfo
import com.example.model.NscConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale

object CertAnalyzer {

    suspend fun parseCertificateUri(context: Context, uri: Uri): Result<CertInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = ApkAnalyzer.resolveDisplayName(context, uri)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read certificate file")
            val cf = CertificateFactory.getInstance("X.509")
            val cert = cf.generateCertificate(ByteArrayInputStream(bytes)) as? X509Certificate
                ?: error("File is not a valid X.509 certificate")
            val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            CertInfo(
                fileName = displayName,
                subject = cert.subjectX500Principal.name,
                issuer = cert.issuerX500Principal.name,
                serialHex = cert.serialNumber.toString(16).uppercase(Locale.US),
                sigAlg = cert.sigAlgName,
                notBefore = dateFmt.format(cert.notBefore),
                notAfter = dateFmt.format(cert.notAfter),
                sha1 = ApkAnalyzer.digestHex(cert.encoded, "SHA-1"),
                sha256 = ApkAnalyzer.digestHex(cert.encoded, "SHA-256")
            )
        }
    }

    fun generateNscXml(config: NscConfig): String {
        val rawName = config.certRawName
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_]"), "_")
            .trim('_')
            .ifBlank { "custom_ca" }
        val overrideAttr = if (config.overridePins) """ overridePins="true"""" else ""
        val anchors = buildList {
            if (config.includeCustomCert) {
                add("""            <certificates src="@raw/$rawName"$overrideAttr />""")
            }
            if (config.includeSystem) {
                add("""            <certificates src="system"$overrideAttr />""")
            }
            if (config.includeUser) {
                add("""            <certificates src="user"$overrideAttr />""")
            }
        }.joinToString("\n")

        val domains = config.domainsText
            .split(',', '\n', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val domainEntries = domains.joinToString("\n") { domain ->
            """        <domain includeSubdomains="true">$domain</domain>"""
        }

        val cleartext = if (config.cleartextPermitted) "true" else "false"

        return buildString {
            appendLine("""<?xml version="1.0" encoding="utf-8"?>""")
            appendLine("""<network-security-config xmlns:android="http://schemas.android.com/apk/res/android">""")
            if (domains.isNotEmpty()) {
                appendLine("""    <domain-config cleartextTrafficPermitted="$cleartext">""")
                appendLine(domainEntries)
                if (anchors.isNotEmpty()) {
                    appendLine("""        <trust-anchors>""")
                    appendLine(anchors)
                    appendLine("""        </trust-anchors>""")
                }
                appendLine("""    </domain-config>""")
            }
            appendLine("""    <base-config cleartextTrafficPermitted="$cleartext">""")
            if (anchors.isNotEmpty()) {
                appendLine("""        <trust-anchors>""")
                appendLine(anchors)
                appendLine("""        </trust-anchors>""")
            }
            appendLine("""    </base-config>""")
            appendLine("""    <debug-overrides cleartextTrafficPermitted="$cleartext">""")
            if (anchors.isNotEmpty()) {
                appendLine("""        <trust-anchors>""")
                appendLine(anchors)
                appendLine("""        </trust-anchors>""")
            }
            appendLine("""    </debug-overrides>""")
            append("""</network-security-config>""")
        }
    }
}
