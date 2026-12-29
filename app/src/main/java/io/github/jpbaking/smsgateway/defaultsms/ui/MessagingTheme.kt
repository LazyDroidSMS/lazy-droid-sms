package io.github.jpbaking.smsgateway.defaultsms.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jpbaking.smsgateway.R
import io.github.jpbaking.smsgateway.defaultsms.PhoneContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Laid out like the messaging app Galaxy phones come with: a big title that shrinks while
// scrolling, content in rounded panels on a plain background, and controls near the thumb.

private val Light = lightColorScheme(
    primary = Color(0xFF0A6EDD),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0A6EDD),
    onPrimaryContainer = Color.White,
    background = Color(0xFFF2F3F7),
    onBackground = Color(0xFF0B0B0C),
    surface = Color(0xFFF2F3F7),
    onSurface = Color(0xFF0B0B0C),
    onSurfaceVariant = Color(0xFF66676C),
    surfaceContainer = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFE4E5EA),
    outlineVariant = Color(0xFFE4E5EA),
    error = Color(0xFFD0342C),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF6DAEFF),
    onPrimary = Color(0xFF00264F),
    primaryContainer = Color(0xFF1B5DB0),
    onPrimaryContainer = Color.White,
    background = Color.Black,
    onBackground = Color(0xFFF7F7F9),
    surface = Color.Black,
    onSurface = Color(0xFFF7F7F9),
    onSurfaceVariant = Color(0xFFA0A1A8),
    surfaceContainer = Color(0xFF1C1C1F),
    surfaceContainerLow = Color(0xFF1C1C1F),
    surfaceContainerHigh = Color(0xFF2A2A2E),
    surfaceContainerHighest = Color(0xFF36363B),
    outlineVariant = Color(0xFF303034),
    error = Color(0xFFFF7A70),
)

@Composable
fun MessagingTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

private val COLLAPSED = 56.dp

/** The title fills the top third of the screen, and shrinks into the toolbar while scrolling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CollapsingHeader(
    title: String,
    subtitle: String?,
    behavior: TopAppBarScrollBehavior,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit,
) {
    val screen = LocalConfiguration.current.screenHeightDp.dp
    // Sideways there's no room for it, so the title starts small.
    val expanded = if (screen < 500.dp) COLLAPSED else minOf(screen * 0.32f, 270.dp)
    val density = LocalDensity.current
    val range = with(density) { (expanded - COLLAPSED).toPx() }
    SideEffect { if (behavior.state.heightOffsetLimit != -range) behavior.state.heightOffsetLimit = -range }
    val fraction = if (range == 0f) 1f else behavior.state.collapsedFraction
    val height = with(density) { (range + behavior.state.heightOffset.coerceIn(-range, 0f)).toDp() } + COLLAPSED

    Box(Modifier.fillMaxWidth().statusBarsPadding().height(height)) {
        Column(
            Modifier.fillMaxSize().padding(bottom = COLLAPSED).alpha((1f - fraction * 2).coerceIn(0f, 1f)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (fraction < 0.5f) {
                Text(title, fontSize = 34.sp, fontWeight = FontWeight.Normal, maxLines = 1)
                subtitle?.let { Text(it, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(COLLAPSED).align(Alignment.BottomCenter).padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Text(
                if (fraction >= 0.5f) title else "",
                fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 12.dp).alpha((fraction * 2 - 1f).coerceIn(0f, 1f)),
            )
            actions()
        }
    }
}

@Composable
internal fun BarIcon(icon: Int, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(painterResource(icon), contentDescription = label, Modifier.size(24.dp)) }
}

/** Rounds the outer corners of a panel that is made of list rows. */
internal fun panelShape(index: Int, count: Int, radius: Dp = 26.dp): Shape = RoundedCornerShape(
    topStart = if (index == 0) radius else 0.dp,
    topEnd = if (index == 0) radius else 0.dp,
    bottomStart = if (index == count - 1) radius else 0.dp,
    bottomEnd = if (index == count - 1) radius else 0.dp,
)

private val avatarColors = listOf(0xFF5B8DEF, 0xFF46A67A, 0xFFE08A3C, 0xFF9A72D9, 0xFFD8668C, 0xFF3FA3B5).map(::Color)

@Composable
internal fun Avatar(address: String, contact: PhoneContact?, size: Dp = 44.dp) {
    val context = LocalContext.current
    val photo by produceState<ImageBitmap?>(null, contact?.photo) {
        val uri = contact?.photo
        value = if (uri == null) null else withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use(android.graphics.BitmapFactory::decodeStream)?.asImageBitmap()
            }.getOrNull()
        }
    }
    val color = avatarColors[(address.hashCode() and Int.MAX_VALUE) % avatarColors.size]
    Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        val bitmap = photo
        val initial = contact?.name?.firstOrNull { it.isLetterOrDigit() }?.uppercase()
        when {
            bitmap != null -> Image(bitmap, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            initial != null -> Text(initial, color = Color.White, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Medium)
            else -> Icon(painterResource(R.drawable.ic_person), contentDescription = null, Modifier.size(size * 0.6f), tint = Color.White)
        }
    }
}

@Composable
internal fun EmptyText(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The time today, else the date. */
@Composable
internal fun listTime(millis: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = millis }
    val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
    return when {
        sameYear && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR) -> clockTime(millis)
        sameYear -> pattern("MMMd", millis)
        else -> pattern("yMMMd", millis)
    }
}

@Composable
internal fun clockTime(millis: Long): String = DateFormat.getTimeFormat(LocalContext.current).format(Date(millis))

internal fun longDate(millis: Long): String = pattern("yMMMMEEEEd", millis)

internal fun sameDay(a: Long, b: Long): Boolean {
    val x = Calendar.getInstance().apply { timeInMillis = a }
    val y = Calendar.getInstance().apply { timeInMillis = b }
    return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
}

private fun pattern(skeleton: String, millis: Long): String {
    val locale = Locale.getDefault()
    return java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(millis))
}
