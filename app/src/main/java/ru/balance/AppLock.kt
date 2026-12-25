package ru.balance

import android.app.Application
import android.app.KeyguardManager
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.*
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException

internal enum class Challenge { ENABLE, DISABLE, UNLOCK }

internal class AppLock(app: Application) : AndroidViewModel(app) {
    private val local = (app as BalanceApp).local
    var ready by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)
        private set
    var locked by mutableStateOf(true)
        private set
    var error by mutableStateOf("")
        private set
    var pending: Challenge? = null
        private set
    private var foreground = false
    private var writing = false

    init { load() }

    fun load() {
        viewModelScope.launch {
            error = ""
            try {
                enabled = local.lockEnabled.first()
                locked = enabled
                ready = true
            } catch (_: IOException) {
                error = "Не удалось проверить настройки защиты."
            }
        }
    }

    fun start() { foreground = true }
    fun stop() {
        foreground = false
        if (enabled) locked = true
    }

    fun lockNow() {
        if (enabled) locked = true
    }

    fun begin(): Boolean {
        if (!ready || pending != null || writing) return false
        error = ""
        pending = when {
            locked -> Challenge.UNLOCK
            enabled -> Challenge.DISABLE
            else -> Challenge.ENABLE
        }
        return true
    }

    fun cancel(message: String) {
        pending = null
        error = message
    }

    fun authenticated() {
        val action = pending ?: return
        pending = null
        if (action == Challenge.UNLOCK) {
            locked = !foreground
            return
        }
        writing = true
        viewModelScope.launch {
            try {
                val next = action == Challenge.ENABLE
                local.setLockEnabled(next)
                enabled = next
                locked = next && !foreground
            } catch (_: IOException) {
                error = "Не удалось сохранить настройку."
            } finally { writing = false }
        }
    }
}

internal class DevicePrompt(private val activity: MainActivity, private val gate: AppLock) {
    private val methods = DEVICE_CREDENTIAL or
        if (Build.VERSION.SDK_INT >= 30) BIOMETRIC_STRONG else BIOMETRIC_WEAK
    private val prompt = BiometricPrompt(activity, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = gate.authenticated()
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            gate.cancel(when (errorCode) {
                BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                    "Слишком много попыток. Разблокируйте устройство и повторите."
                else -> "Проверка не завершена. Попробуйте ещё раз."
            })
        }
    })

    fun request() {
        if (!gate.begin()) return
        if (!activity.getSystemService(KeyguardManager::class.java).isDeviceSecure ||
            BiometricManager.from(activity).canAuthenticate(methods) != BiometricManager.BIOMETRIC_SUCCESS) {
            gate.cancel("Настройте блокировку экрана в системных настройках Android.")
            return
        }
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
            .setTitle("Баланс")
            .setSubtitle(if (gate.locked) "Открыть приложение" else "Изменить защиту приложения")
            .setAllowedAuthenticators(methods)
            .build())
    }
}

internal val LocalGate = staticCompositionLocalOf<Pair<AppLock, () -> Unit>?> { null }

@Composable
internal fun LockedScreen(gate: AppLock, request: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Title("Баланс")
        if (gate.error.isNotEmpty()) Text(gate.error)
        when {
            gate.ready -> Action("Разблокировать", request)
            gate.error.isNotEmpty() -> Action("Проверить ещё раз", gate::load)
            else -> CircularProgressIndicator()
        }
    }
}

@Composable
internal fun SecurityOptions() {
    val controls = LocalGate.current
    Panel {
        Title("Блокировка приложения")
        Text("При запуске и после сворачивания Android запросит биометрию или код блокировки устройства.")
        if (controls != null) {
            val (gate, request) = controls
            if (gate.error.isNotBlank()) Text(gate.error, color = MaterialTheme.colorScheme.error)
            Action(if (gate.enabled) "Отключить блокировку" else "Включить блокировку", request)
            if (gate.enabled) Link("Заблокировать сейчас", gate::lockNow)
        }
    }
    Panel {
        Title("Защита данных")
        Text("Книги зашифрованы с помощью Android Keystore. Для переноса на другое устройство заранее создайте копию с паролем.")
        Text("Снимки экрана разрешены только в деморежиме.")
    }
}
