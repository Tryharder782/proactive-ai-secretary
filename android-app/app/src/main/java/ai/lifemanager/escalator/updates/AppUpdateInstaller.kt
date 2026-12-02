package ai.lifemanager.escalator.updates

import ai.lifemanager.escalator.net.dto.AppUpdateInfoResponse
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface InstallLaunchResult {
    data object Launched : InstallLaunchResult
    data object PermissionRequired : InstallLaunchResult
    data class Failed(val message: String) : InstallLaunchResult
}

object AppUpdateInstaller {
    private val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun downloadVerifiedApk(
        context: Context,
        baseUrl: String,
        deviceToken: String,
        remote: AppUpdateInfoResponse,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val expectedSha = remote.sha256?.trim()?.lowercase()
                ?.takeIf { it.length == 64 }
                ?: error("Сервер не передал SHA-256 обновления.")
            val relPath = remote.downloadPath?.trim()?.takeIf { it.startsWith("/") }
                ?: "/api/v1/system/app-update/apk"
            val url = "${baseUrl.trimEnd('/')}$relPath"

            val dir = File(context.cacheDir, "apk_updates").apply { mkdirs() }
            val tempFile = File(dir, "update.apk.tmp")
            val finalFile = File(dir, "update.apk")
            if (tempFile.exists()) tempFile.delete()

            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $deviceToken")
                .get()
                .build()

            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Не удалось скачать APK (HTTP ${resp.code}).")
                }
                val body = resp.body ?: error("Сервер вернул пустой ответ.")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: remote.sizeBytes ?: -1L
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(16 * 1024)
                var copied = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            copied += read
                            if (totalBytes > 0L) {
                                onProgress((copied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                        output.fd.sync()
                    }
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (actualSha != expectedSha) {
                    tempFile.delete()
                    error("Контрольная сумма APK не совпала. Повторите загрузку.")
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                error("Не удалось сохранить скачанный APK во временный каталог.")
            }
            onProgress(1f)
            finalFile
        }
    }

    fun launchInstall(context: Context, apkFile: File): InstallLaunchResult {
        if (!apkFile.isFile) {
            return InstallLaunchResult.Failed("Файл обновления не найден. Скачайте заново.")
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", context.packageName, null)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching {
                context.startActivity(settingsIntent)
                InstallLaunchResult.PermissionRequired
            }.getOrElse {
                InstallLaunchResult.Failed("Разрешите установку из неизвестных источников в настройках Android.")
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(installIntent)
            InstallLaunchResult.Launched
        }.getOrElse { error ->
            InstallLaunchResult.Failed("Не удалось открыть установщик Android: ${error.message ?: "ошибка"}")
        }
    }
}
