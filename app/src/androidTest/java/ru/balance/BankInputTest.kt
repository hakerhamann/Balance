package ru.balance

import android.graphics.*
import android.graphics.pdf.PdfDocument
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import ru.balance.domain.*

class BankInputTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val reader = BankInput(instrumentation.targetContext)
    private val headings = listOf("Сбербанк Потребительский кредит","Сбербанк СберКарта",
        "Альфа-Банк Кредитная карта","Ozon Банк Кредитная Ozon Карта","Локо-Банк Автокредит")

    @Test fun textLayer() = runBlocking {
        for (i in headings.indices) {
            val file = instrumentation.context.assets.open("bank$i.pdf").use { it.readBytes() }
            val pages=reader.extract(file,"application/pdf")
            check(!pages.single().ocr)
            val data=BankParser.parse(pages,"test").single().data
            assertEquals(1250050L,data.principal)
            assertEquals("35.123",data[Field.APR])
            assertEquals(3510L,data.amount(Field.RATE))
            assertEquals(listOf(Bank.SBER,Bank.SBER,Bank.ALFA,Bank.OZON,Bank.LOKO)[i],data.bank)
        }
    }

    private fun image(i: Int): Bitmap {
        val bitmap=Bitmap.createBitmap(870,230,Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            val dark=i%2==1
            drawColor(if (dark) Color.BLACK else Color.WHITE)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=39f; color=if(dark) Color.WHITE else Color.BLACK }
            listOf(headings[i],"Основной долг 12500,50","Ставка 35,10 %").forEachIndexed { n,line ->
                drawText(line,25f,60f+65f*n,paint)
            }
        }
        return bitmap
    }

    @Test fun russianOffline() = runBlocking {
        for (i in headings.indices) {
            val bytes=ByteArrayOutputStream().also { image(i).compress(Bitmap.CompressFormat.PNG,100,it) }.toByteArray()
            val page=reader.extract(bytes,"image/png").single()
            check(page.ocr)
            val data=BankParser.parse(listOf(page),"test").single().data
            assertEquals("Снимок $i",1250050L,data.principal)
            assertEquals("Снимок $i",3510L,data.amount(Field.RATE))
            assertEquals("Снимок $i",listOf(Bank.SBER,Bank.SBER,Bank.ALFA,Bank.OZON,Bank.LOKO)[i],data.bank)
        }
    }

    @Test fun scanned() = runBlocking {
        val bytes=ByteArrayOutputStream()
        val pdf=PdfDocument()
        try {
            val page=pdf.startPage(PdfDocument.PageInfo.Builder(870,230,1).create())
            page.canvas.drawBitmap(image(0),0f,0f,null)
            pdf.finishPage(page)
            pdf.writeTo(bytes)
        } finally { pdf.close() }
        val pages=reader.extract(bytes.toByteArray(),"application/pdf")
        check(pages.single().ocr)
        assertEquals(1250050L,BankParser.parse(pages,"test").single().data.principal)
    }

    @Test fun invalidInput() = runBlocking {
        for (type in listOf("image/png","image/webp","application/pdf","text/plain")) {
            assertTrue(runCatching { reader.extract(byteArrayOf(0,0,0,1),type) }.isFailure)
        }
    }
}
