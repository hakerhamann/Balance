package ru.balance

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import ru.balance.storage.Cloud

internal fun Cloud.otherRole() = if (role=="wife") "husband" else "wife"

internal fun decodeAvatar(value:String) = runCatching {
    val bytes=Base64.decode(value,Base64.DEFAULT)
    val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
    require(opts.outWidth in 1..256 && opts.outHeight in 1..256)
    requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size)).asImageBitmap()
}.getOrNull()

internal suspend fun android.content.Context.readAvatar(uri: android.net.Uri) = withContext(Dispatchers.IO) {
    require(uri.scheme=="content")
    val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    fun read() = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opts) }
    read()
    require(opts.outWidth in 1..30000 && opts.outHeight in 1..30000)
    while(maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize.coerceAtLeast(1)>1024)
        opts.inSampleSize=opts.inSampleSize.coerceAtLeast(1)*2
    opts.inJustDecodeBounds=false
    val src=requireNotNull(read())
    val size=minOf(src.width,src.height)
    val angle=runCatching { contentResolver.openInputStream(uri)?.use { when(android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1)) {6->90;3->180;8->270;else->0} } }.getOrNull() ?: 0
    val square=Bitmap.createBitmap(src,(src.width-size)/2,(src.height-size)/2,size,size,
        android.graphics.Matrix().apply { postRotate(angle.toFloat()) },true)
    val thumb=Bitmap.createScaledBitmap(square,192,192,true)
    val out=java.io.ByteArrayOutputStream()
    check(thumb.compress(Bitmap.CompressFormat.JPEG,85,out))
    Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP)
}

@Composable
internal fun AvatarSettings(vm: BalanceModel, space:String) {
    val images by vm.cloud.avatars.collectAsStateWithLifecycle()
    val activity=androidx.activity.compose.LocalActivity.current as? MainActivity
    val image=images[vm.cloud.role]
    Avatar(if(vm.cloud.role=="wife") "Ж" else "М",image) { activity?.pickAvatar(space) }
    Link(if(image==null) "Добавить аватар" else "Изменить аватар") { activity?.pickAvatar(space) }
    Caption("Второй участник увидит квадратную миниатюру.")
    if(image!=null) Link("Убрать аватар") { vm.network { vm.cloud.avatar("",space) } }
}

@Composable
internal fun PartnerControl(vm: BalanceModel) {
    val version by vm.cloud.partnerVersion.collectAsStateWithLifecycle()
    val label=if(vm.cloud.role=="wife") "мужа" else "жены"
    var requested by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { try { vm.cloud.refreshDevices() } catch (_:java.io.IOException) {} }
    if(version.isEmpty()) {
        Link("Проверить привязку телефона $label") { vm.network {
            vm.cloud.refreshDevices()
            if(vm.cloud.partnerVersion.value.isEmpty()) vm.notice("Телефон не привязан")
        } }
    } else Link("Отвязать телефон $label") { requested=version }
    if(requested.isNotEmpty()) AlertDialog(onDismissRequest={requested=""},
        title={Title("Отвязать телефон $label?")},
        text={Text("Доступ этого устройства к серверу прекратится. Книга сохранится. Неотправленные изменения останутся на старом телефоне. Без сети отзыв подействует при подключении. Свободную роль займёт первый, кто её выберет.")},
        confirmButton={TextButton(onClick={
            val expected=requested
            requested=""
            vm.network { vm.cloud.unlinkPartner(expected); vm.notice("Телефон $label отвязан") }
        }) { Text("Отвязать") }},
        dismissButton={TextButton(onClick={requested=""}) { Text("Отмена") }})
}
