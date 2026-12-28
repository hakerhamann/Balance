package ru.balance

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest

private const val repo = "hakerhamann/Balance"
internal data class UpdateStatus(val label: String, val percent: Int? = null)

internal fun downloadStatus(bytes: Int, size: Long): UpdateStatus {
    val percent = if (size > 0) (bytes * 100L / size).coerceIn(0,100).toInt() else null
    return UpdateStatus("Загрузка обновления", percent)
}

private fun fetch(url: String, limit: Int, target: File? = null,
                  progress: ((Int, Long) -> Unit)? = null): ByteArray {
    val c = URL(url).openConnection() as javax.net.ssl.HttpsURLConnection
    c.connectTimeout = 12000
    c.readTimeout = 30000
    try {
        require(c.responseCode == 200 && c.contentLengthLong <= limit)
        val size = c.contentLengthLong
        return c.inputStream.use { input ->
            val memory = java.io.ByteArrayOutputStream()
            (target?.outputStream() ?: memory).use { out ->
            var total = 0
            val block = ByteArray(65536)
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                total += n
                require(total <= limit)
                out.write(block,0,n)
                progress?.invoke(total,size)
            }
            }
            memory.toByteArray()
        }
    } finally { c.disconnect() }
}

@Suppress("DEPRECATION")
internal fun MainActivity.checkRelease() {
    if (BuildConfig.DEBUG || packageName != "ru.balance") return
    if (updateStatus != null) return
    updateStatus = UpdateStatus("Проверяем наличие обновлений…")
    fun feedback(message:String) {
        android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_LONG).show()
    }
    lifecycleScope.launch {
        try {
            val file = withContext(Dispatchers.IO) {
                val data = JSONObject(fetch("https://api.github.com/repos/$repo/releases/latest",524288).decodeToString())
                require(!data.getBoolean("draft") && !data.getBoolean("prerelease"))
                val tag = data.getString("tag_name")
                require(tag.matches(Regex("""v\d+\.\d+\.\d+""")))
                val version = tag.drop(1)
                val code = Regex("""(?m)^versionCode=(\d+)\s*$""").find(data.getString("body"))!!.groupValues[1].toInt()
                if (code <= BuildConfig.VERSION_CODE) return@withContext null
                val name = "Balance-$version.apk"
                val url = "https://github.com/$repo/releases/download/$tag/$name"
                val hash = fetch("$url.sha256",512).decodeToString().trim().substringBefore(" ")
                require(hash.matches(Regex("[a-f0-9]{64}")))
                val folder = File(cacheDir,"updates").apply { mkdirs() }
                val apk = File(folder,name)
                if (!apk.exists()) {
                    val part = File.createTempFile("update", ".part", folder)
                    try {
                        updateStatus = downloadStatus(0,0)
                        fetch(url,120000000,part) { bytes,size ->
                            ensureActive()
                            updateStatus = downloadStatus(bytes,size)
                        }
                        check(part.renameTo(apk))
                    } finally { part.delete() }
                }
                updateStatus = UpdateStatus("Проверяем файл и подпись…")
                val digest = MessageDigest.getInstance("SHA-256")
                apk.inputStream().use { java.security.DigestInputStream(it,digest).use { stream ->
                    val buffer = ByteArray(65536)
                    while (stream.read(buffer) >= 0) ensureActive()
                } }
                if (digest.digest().joinToString("") { "%02x".format(it) } != hash) {
                    apk.delete()
                    error("SHA-256")
                }
                val pm = packageManager
                val next = requireNotNull(pm.getPackageArchiveInfo(apk.path,PackageManager.GET_SIGNATURES))
                val current = pm.getPackageInfo(packageName,PackageManager.GET_SIGNATURES)
                require(next.packageName == packageName && next.versionCode == code && next.versionName == version)
                require(requireNotNull(next.signatures).single() == requireNotNull(current.signatures).single())
                require(requireNotNull(next.applicationInfo).flags and (ApplicationInfo.FLAG_DEBUGGABLE or ApplicationInfo.FLAG_TEST_ONLY) == 0)
                apk
            }
            if(file==null) { feedback("Установлена последняя версия"); return@launch }
            if (isFinishing || isDestroyed) return@launch
            AlertDialog.Builder(this@checkRelease).setTitle("Доступно обновление")
                .setMessage("Установить ${file.name} с сохранением данных?")
                .setNegativeButton("Позже",null)
                .setPositiveButton("Установить") { _,_ ->
                    val uri = FileProvider.getUriForFile(this@checkRelease,"$packageName.updates",file)
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                        .onFailure { android.widget.Toast.makeText(this@checkRelease,"Установка недоступна",android.widget.Toast.LENGTH_LONG).show() }
                }.show()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { feedback("Не удалось проверить обновление. Повторите позже.") }
        finally { updateStatus=null }
    }
}
