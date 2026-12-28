package ru.balance

import android.content.Context
import android.graphics.*
import android.media.ExifInterface
import android.net.Uri
import android.os.SystemClock
import com.googlecode.tesseract.android.TessBaseAPI
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.balance.domain.Page

internal const val MAX_FILES = 12
internal const val MAX_SOURCE = 12 * 1024 * 1024
internal val importTypes = arrayOf("application/pdf","image/png","image/jpeg","image/webp","text/plain")
internal data class Input(val uri: Uri? = null,val text: String? = null,val kind: BankFile? = null)
internal class SourceError(val reason: String) : Exception()

internal class BankInput(private val context: Context) {
    companion object { private val engine = Mutex() }

    suspend fun read(input: Input,password: String,seen: MutableSet<String>): List<Page> = withContext(Dispatchers.IO) {
        engine.withLock {
            val mime: String
            val bytes = if (input.uri!=null) {
                val uri = input.uri
                if (uri.scheme!="content" || uri.authority.isNullOrBlank() ||
                    context.packageManager.resolveContentProvider(uri.authority!!,0)?.applicationInfo?.uid == context.applicationInfo.uid)
                    throw SourceError("Нужен файл из системного выбора")
                mime = context.contentResolver.getType(uri) ?: throw SourceError("Нет типа файла")
                if (input.kind!=null && mime !in input.kind.types) throw SourceError("Тип файла не соответствует выбранному разделу")
                if (mime !in importTypes) throw SourceError("Поддерживаются PDF, PNG, JPEG, WebP и текст")
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val result = ByteArrayOutputStream()
                    val buffer = ByteArray(16384)
                    while (true) {
                        ensureActive()
                        val size = stream.read(buffer)
                        if (size<0) break
                        if (result.size()+size>MAX_SOURCE) throw SourceError("Больше 12 МиБ. Разделите документ")
                        result.write(buffer,0,size)
                    }
                    result.toByteArray()
                } ?: throw SourceError("Доступ к документу отозван")
            } else {
                mime = "text/plain"
                require(input.text!=null && input.text.length<=350000)
                input.text.toByteArray()
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            try { if (!seen.add(hash)) emptyList() else extract(bytes,mime,password) }
            finally { bytes.fill(0) }
        }
    }

    internal suspend fun extract(bytes: ByteArray, mime: String, password: String = ""): List<Page> {
        val start = SystemClock.elapsedRealtime()
        var scans=0
        suspend fun checkTime() {
            currentCoroutineContext().ensureActive()
            if (SystemClock.elapsedRealtime()-start>120000) throw SourceError("Долгое чтение. Разделите документ")
        }
        suspend fun scan(bitmap: Bitmap,page: Int,orientation: Int = 0): Page {
            try {
                checkTime()
                if (++scans>8) throw SourceError("Разделите скан на части по 8 страниц")
                val text = recognize(bitmap,orientation)
                checkTime()
                return Page(text,page,true)
            } finally { bitmap.recycle() }
        }
        require(bytes.size in 4..MAX_SOURCE)
        val head = String(bytes,0,minOf(12,bytes.size),Charsets.ISO_8859_1)
        val actual = when {
            head.startsWith("%PDF-") -> "application/pdf"
            head.startsWith("\u0089PNG\r\n\u001a\n") -> "image/png"
            head.startsWith("\u00ff\u00d8\u00ff") -> "image/jpeg"
            head.startsWith("RIFF") && head.endsWith("WEBP") -> "image/webp"
            else -> "text/plain"
        }
        if (mime!=actual) throw SourceError("Содержимое не совпадает с форматом файла")
        if (mime=="text/plain") {
            if (bytes.size>700000 || 0.toByte() in bytes) throw SourceError("Ожидается текст UTF-8")
            return listOf(Page(bytes.decodeToString(throwOnInvalidSequence=true)))
        }
        if (mime=="application/pdf") {
            PDFBoxResourceLoader.init(context.applicationContext)
            PDDocument.load(bytes,password).use { doc ->
                if (!doc.currentAccessPermission.canExtractContent()) throw SourceError("Документ запрещает извлечение текста")
                if (doc.numberOfPages !in 1..40) throw SourceError("Разделите PDF на части до 40 страниц")
                val stripper = PDFTextStripper().apply { sortByPosition=true }
                val renderer=PDFRenderer(doc)
                var chars=0
                return (1..doc.numberOfPages).map { page ->
                    checkTime()
                    stripper.startPage=page
                    stripper.endPage=page
                    val text=stripper.getText(doc)
                    chars+=text.length
                    if (chars>350000) throw SourceError("Слишком много текста. Выберите нужные страницы")
                    if (text.count(Char::isLetter)>=8 && text.count { it=='�' }<4) Page(text,page)
                    else {
                        val box=doc.getPage(page-1).cropBox
                        require(box.width in 1f..5000f && box.height in 1f..5000f)
                        scan(renderer.renderImage(page-1,minOf(2f,1900f/maxOf(box.width,box.height))),page)
                    }
                }
            }
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
        if (options.outWidth !in 1..16000 || options.outHeight !in 1..16000 ||
            options.outWidth.toLong()*options.outHeight>24000000) throw SourceError("Изображение слишком большое или повреждено")
        options.inJustDecodeBounds=false
        while (maxOf(options.outWidth,options.outHeight)/options.inSampleSize.coerceAtLeast(1)>2600)
            options.inSampleSize=options.inSampleSize.coerceAtLeast(1)*2
        val angle = runCatching { when (ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)) { 6 -> 90; 3 -> 180; 8 -> 270; else -> 0 } }.getOrDefault(0)
        return listOf(scan(requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)),1,angle))
    }

    private fun recognize(source: Bitmap,angle: Int): String {
        val folder=File(context.filesDir,"bank-ocr")
        File(folder,"tessdata").mkdirs()
        for (lang in listOf("rus","eng")) {
            val path="tessdata/$lang.traineddata"
            val file=File(folder,path)
            if (!file.exists()) {
                val tmp=File(folder,"$lang.part")
                context.assets.open(path).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                check(tmp.renameTo(file))
            }
        }
        val matrix=Matrix().apply { postRotate(angle.toFloat()) }
        val rotated=Bitmap.createBitmap(source,0,0,source.width,source.height,matrix,true)
        val scale=minOf(2f,1800f/maxOf(rotated.width,rotated.height))
        val copy=Bitmap.createBitmap(maxOf(1,(rotated.width*scale).toInt()),maxOf(1,(rotated.height*scale).toInt()),Bitmap.Config.ARGB_8888)
        val dark=(0 until 16).count { Color.red(rotated.getPixel(rotated.width*(it%4)/4,rotated.height*(it/4)/4))<115 }>8
        val contrast=if(dark) -1.12f else 1.12f
        val offset=if(dark) 270f else -15f
        val transform=ColorMatrix().apply {
            setSaturation(0f)
            postConcat(ColorMatrix(floatArrayOf(contrast,0f,0f,0f,offset,0f,contrast,0f,0f,offset,0f,0f,contrast,0f,offset,0f,0f,0f,1f,0f)))
        }
        Canvas(copy).apply {
            drawColor(Color.WHITE)
            drawBitmap(rotated,null,Rect(0,0,width,height),Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter=ColorMatrixColorFilter(transform) })
        }
        if (rotated!==source) rotated.recycle()
        val api=TessBaseAPI()
        try {
            check(api.init(folder.absolutePath,"rus+eng"))
            api.pageSegMode=TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
            api.setImage(copy)
            return api.getUTF8Text().orEmpty()
        } finally { api.recycle(); copy.recycle() }
    }
}
