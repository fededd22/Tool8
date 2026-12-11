package com.example.data

import android.content.Context
import android.net.Uri
import com.example.model.PatchMode
import com.example.model.PatchOptions
import com.example.model.PickedFileInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class JobStatusResponse(
    val status: String,
    val name: String,
    val output: String?,
    val lines: List<String>,
    val next: Int
)

class PatcherApiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val healthClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun checkHealth(baseUrl: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = PreferencesRepository.normalizeBaseUrl(baseUrl)
            val request = Request.Builder()
                .url("$clean/healthz")
                .get()
                .build()
            healthClient.newCall(request).execute().use { response ->
                response.isSuccessful && (response.body?.string()?.trim() == "ok")
            }
        }
    }

    suspend fun submitJob(
        context: Context,
        baseUrl: String,
        apkFile: PickedFileInfo,
        certFile: PickedFileInfo?,
        options: PatchOptions,
        onUploadProgress: (Float) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = PreferencesRepository.normalizeBaseUrl(baseUrl)
            val builder = MultipartBody.Builder().setType(MultipartBody.FORM)

            val apkBody = UriRequestBody(
                context = context,
                uri = apkFile.uri,
                contentType = "application/vnd.android.package-archive",
                totalBytes = apkFile.sizeBytes,
                onProgress = onUploadProgress
            )
            builder.addFormDataPart("apk", apkFile.displayName, apkBody)
            builder.addFormDataPart("mode", options.mode.apiValue)

            if (options.mode == PatchMode.DEFAULT) {
                if (options.flutter) builder.addFormDataPart("flutter", "1")
                if (options.pairip) builder.addFormDataPart("pairip", "1")
                if (options.noScreenshotBlock) builder.addFormDataPart("no_screenshot_block", "1")
                if (options.noUsbCheck) builder.addFormDataPart("no_usb_check", "1")
                if (options.spoofPkg) builder.addFormDataPart("spoof_pkg", "1")
                if (certFile != null) {
                    val certBody = UriRequestBody(
                        context = context,
                        uri = certFile.uri,
                        contentType = "application/x-x509-ca-cert",
                        totalBytes = certFile.sizeBytes,
                        onProgress = {}
                    )
                    builder.addFormDataPart("cert", certFile.displayName, certBody)
                }
            }

            if (options.apkEditor) builder.addFormDataPart("apkeditor", "1")
            if (options.unsigned) builder.addFormDataPart("unsigned", "1")
            if (options.emulator) builder.addFormDataPart("emulator", "1")
            if (options.byMoon) builder.addFormDataPart("by_moon", "1")

            val request = Request.Builder()
                .url("$clean/api/jobs")
                .post(builder.build())
                .build()

            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrNull()
                if (response.code != 201) {
                    val err = json?.optString("error")?.takeIf { it.isNotBlank() }
                        ?: "HTTP ${response.code}"
                    error(err)
                }
                val id = json?.optString("id").orEmpty()
                if (id.isBlank()) error("Missing job id in server response")
                onUploadProgress(1f)
                id
            }
        }
    }

    suspend fun pollJob(baseUrl: String, jobId: String, since: Int): Result<JobStatusResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = PreferencesRepository.normalizeBaseUrl(baseUrl)
                val request = Request.Builder()
                    .url("$clean/api/jobs/$jobId?since=$since")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("HTTP ${response.code}")
                    }
                    val json = JSONObject(response.body?.string().orEmpty())
                    val arr = json.optJSONArray("lines")
                    val lines = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                add(arr.optString(i))
                            }
                        }
                    }
                    JobStatusResponse(
                        status = json.optString("status"),
                        name = json.optString("name"),
                        output = json.optString("output").takeIf { it.isNotBlank() && it != "null" },
                        lines = lines,
                        next = json.optInt("next", since + lines.size)
                    )
                }
            }
        }

    suspend fun downloadResultToUri(
        context: Context,
        baseUrl: String,
        jobId: String,
        targetUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = PreferencesRepository.normalizeBaseUrl(baseUrl)
            val request = Request.Builder()
                .url("$clean/api/jobs/$jobId/download")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Download failed (HTTP ${response.code})")
                val body = response.body ?: error("Empty download body")
                body.byteStream().use { input ->
                    context.contentResolver.openOutputStream(targetUri)?.use { output ->
                        input.copyTo(output)
                    } ?: error("Unable to open output file")
                }
                Unit
            }
        }
    }

    suspend fun deleteJob(baseUrl: String, jobId: String) = withContext(Dispatchers.IO) {
        runCatching {
            val clean = PreferencesRepository.normalizeBaseUrl(baseUrl)
            val request = Request.Builder()
                .url("$clean/api/jobs/$jobId")
                .delete()
                .build()
            client.newCall(request).execute().close()
        }
    }

    private class UriRequestBody(
        private val context: Context,
        private val uri: Uri,
        private val contentType: String,
        private val totalBytes: Long,
        private val onProgress: (Float) -> Unit
    ) : RequestBody() {

        override fun contentType() = contentType.toMediaTypeOrNull()

        override fun contentLength(): Long = if (totalBytes > 0) totalBytes else -1L

        override fun writeTo(sink: BufferedSink) {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Cannot open file stream for upload")
            stream.use { input ->
                val source = input.source()
                var uploaded = 0L
                val bufferSize = 16 * 1024L
                while (true) {
                    val read = source.read(sink.buffer, bufferSize)
                    if (read == -1L) break
                    uploaded += read
                    sink.flush()
                    if (totalBytes > 0) {
                        onProgress((uploaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.99f))
                    }
                }
            }
        }
    }
}
