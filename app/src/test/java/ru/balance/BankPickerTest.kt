package ru.balance

import android.app.Activity
import android.content.*
import android.database.Cursor
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.*
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.Test
import org.junit.Before
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import ru.balance.domain.*
import ru.balance.storage.Document
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="ru-rRU-w320dp-h844dp-mdpi")
class BankPickerTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private val doc=Document("cloud:fixture:device:one",3,Book())
    private var unlocked by mutableStateOf(true)
    private var current by mutableStateOf(doc)
    private lateinit var state: Imports
    private lateinit var intent: Intent
    private var code=0
    private val registry=object: ActivityResultRegistry() {
        override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?) {
            code=requestCode
            intent=input as Intent
        }
    }
    private val owner=object:ActivityResultRegistryOwner {
        override val activityResultRegistry=registry
    }
    @Before fun start() {
        state=Imports(ui.activity.applicationContext,scope)
        state.bank=Bank.SBER
        ui.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                val launch=rememberBankPicker(state)
                if (unlocked) CompositionLocalProvider(LocalBankPicker provides launch) {
                    Column(Modifier.verticalScroll(rememberScrollState())) { BankActions(current,null,state) }
                }
            }
        }
    }
    @After fun stop() { scope.cancel() }
    private fun awaitState(done: () -> Boolean) {
        ui.waitForIdle()
        ui.waitUntil(15000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            done()
        }
    }
    private fun tap(text:String)=ui.onNodeWithText(text).performScrollTo().performClick()
    private fun result(data:Intent) {
        ui.runOnIdle { unlocked=false }
        ui.runOnIdle {
            check(registry.dispatchResult(code,Activity.RESULT_OK,data))
            check(state.base==null && state.items.isEmpty())
        }
    }
    @Test fun pdfReturnsWhileFamilyIsBeingChecked() {
        val pdf=File("src/androidTest/assets/bank0.pdf")
        check(pdf.isFile)
        ShadowContentResolver.registerProviderInternal("fixture",object:ContentProvider() {
            override fun onCreate()=true
            override fun getType(uri:Uri)="application/pdf"
            override fun insert(uri:Uri,values:ContentValues?):Uri?=null
            override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=0
            override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
            override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
        })
        val uri=Uri.parse("content://fixture/1")
        org.robolectric.Shadows.shadowOf(ui.activity.applicationContext.contentResolver)
            .registerInputStreamSupplier(uri) { pdf.inputStream() }
        tap("Добавить PDF")
        check(intent.action==Intent.ACTION_OPEN_DOCUMENT && intent.type=="application/pdf")
        check(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        result(Intent().setData(uri))
        ui.runOnIdle { unlocked=true }
        awaitState { state.attachments.isNotEmpty() || state.problems.isNotEmpty() }
        ui.runOnIdle {
            check(state.items.isEmpty())
            state.load(doc,listOf(Input(text="Дата документа 12.02.2025")),"",null)
        }
        awaitState { state.attachments.size==2 }
        tap("Распознать продукт")
        awaitState { state.items.isNotEmpty() || state.problems.isNotEmpty() }
        ui.runOnIdle {
            check(state.problems.isEmpty()) { state.problems.toString() }
            val row=state.items.single().proposal
            check(row.data[ru.balance.domain.Field.DOCUMENT]=="2025-02-12")
            check(row.data.principal==1250050L && doc.book.debts.isEmpty())
            val after=doc.book.applyBank(listOf(row.copy(verified=true)),doc.revision).book
            check(after.totalDebt==1250050L)
        }
    }
    @Test fun screenshotsCannotCrossDeviceLease() {
        tap("Добавить скриншоты")
        check(intent.type=="image/*" && intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false))
        val one=Uri.parse("content://fixture/one")
        val two=Uri.parse("content://fixture/two")
        val clip=ClipData.newRawUri("test",one).apply { addItem(ClipData.Item(two)) }
        result(Intent().setData(one).apply { clipData=clip })
        ui.runOnIdle {
            check(state.selection?.files?.map { it.uri }==listOf(one,two))
            current=doc.copy(space="cloud:fixture:device:two")
            unlocked=true
        }
        awaitState { state.selection==null }
        check(state.base==null && state.message.contains("изменились"))
    }
    @Test fun cancelAndInvalidUriLeaveBookUntouched() {
        tap("Добавить PDF")
        ui.runOnIdle { registry.dispatchResult(code,Activity.RESULT_CANCELED,null) }
        tap("Добавить скриншоты")
        result(Intent().setData(Uri.parse("file:///wrong")))
        check(state.selection==null && state.problems.isEmpty() && state.message.isNotBlank())
    }
    @Test fun clipboardRequiresReview() {
        val clipboard=ui.activity.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("test","СберКарта;Основной долг 1250;На дату 10.02.2025"))
        tap("Вставить текст")
        check(state.items.isEmpty())
        tap("Прикрепить текст")
        awaitState { state.attachments.isNotEmpty() }
        tap("Распознать продукт")
        awaitState { state.items.isNotEmpty() }
        check(state.items.single().proposal.data.principal==125000L && doc.book.debts.isEmpty())
    }
}
