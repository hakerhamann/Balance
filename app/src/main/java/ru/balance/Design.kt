package ru.balance

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

val Positive = Color(0xFF148047)
val Negative = Color(0xFFC62945)
private val Blue = Color(0xFF2167EF)
val Gutter = 16.dp
private val Corner = RoundedCornerShape(16.dp)

@Composable
fun BalanceTheme(theme: String, content: @Composable () -> Unit) {
    val dark = theme == "Тёмная" || theme == "Системная" && isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(
        primary = Color(0xFFA8C8FF), onPrimary = Color(0xFF002967),
        surface = Color(0xFF1E2430), background = Color(0xFF10151D),
        surfaceVariant = Color(0xFF262F40), secondaryContainer = Color(0xFF203864)
    ) else lightColorScheme(
        primary = Blue, surface = Color.White, background = Color(0xFFF4F6FC),
        surfaceVariant = Color(0xFFE9EEF7), secondaryContainer = Color(0xFFDCE9FF),
        onSurface = Color(0xFF101521), onBackground = Color(0xFF101521),
        onSurfaceVariant = Color(0xFF525C70), error = Negative
    )
    val type = Typography()
    MaterialTheme(
        colorScheme = scheme,
        typography = type.copy(
            bodySmall = type.bodySmall.copy(fontSize = 13.sp, lineHeight = 17.sp),
            bodyLarge = type.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp),
            titleMedium = type.titleMedium.copy(fontWeight = FontWeight.Bold),
            headlineSmall = type.headlineSmall.copy(fontWeight = FontWeight.Bold)
        ),
        shapes = Shapes(medium = Corner, large = Corner), content = content
    )
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = Corner, shadowElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .24f))) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp), content = content)
    }
}

@Composable
fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)

@Composable
fun Action(text: String, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = Corner) { Text(text) }
}

@Composable
fun Link(text: String, onClick: () -> Unit) {
    TextButton(onClick) { Text(text) }
}

@Composable
fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun InfoBadge(number: Int) {
    Box(Modifier.size(30.dp).background(Positive, androidx.compose.foundation.shape.CircleShape),
        contentAlignment = androidx.compose.ui.Alignment.Center) {
        Text(number.toString(), color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

/** Два показателя на одной строке, при крупном шрифте — друг под другом. */
@Composable
fun MetricPair(first: String, firstValue: String, second: String, secondValue: String) {
    val type = MaterialTheme.typography.titleMedium
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        if (width < (maxOf(firstValue.length, secondValue.length) * 18 * scale + 20).dp) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Caption(first)
                Text(firstValue, style = type)
                Caption(second)
                Text(secondValue, style = type)
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Caption(first)
                Text(firstValue, style = type)
            }
            Column(Modifier.weight(1f)) {
                Caption(second)
                Text(secondValue, style = type)
            }
        }
    }
}

@Composable
fun Highlight(label: String, value: String, accent: Color) {
    Surface(shape = Corner, color = accent.copy(alpha = .09f)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Caption(label)
            Text(value, style = MaterialTheme.typography.headlineSmall, color = accent)
        }
    }
}
