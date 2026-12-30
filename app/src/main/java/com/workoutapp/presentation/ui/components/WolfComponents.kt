package com.workoutapp.presentation.ui.components

import android.app.Activity
import android.view.WindowManager
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.workoutapp.presentation.ui.theme.*

@Composable
fun WolfButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, height: Dp = 60.dp) {
    Box(
        modifier
            .heightIn(min = height)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CutCornerShape(bottomEnd = 16.dp))
            .background(WolfBlue)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) { Text(text.uppercase(), style = display(26.sp), color = Ink) }
}

@Composable
fun PanelButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    selected: Boolean = false, container: Color = NightRaised, height: Dp = 48.dp, icon: ImageVector? = null, enabled: Boolean = true
) {
    Row(
        modifier
            .heightIn(min = height)
            .alpha(if (enabled) 1f else 0.4f)
            .background(if (selected) WolfBlue else container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        val color = if (selected) Ink else TextPrimary
        if (icon != null) Icon(icon, null, Modifier.padding(end = 8.dp).size(20.dp), tint = color)
        Text(text, style = MaterialTheme.typography.labelLarge, color = color, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier.heightIn(min = 48.dp).alpha(if (enabled) 1f else 0.4f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun WolfIconButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit, tint: Color = TextPrimary) {
    IconButton(onClick = onClick) { Icon(painterResource(icon), description, Modifier.size(24.dp), tint = tint) }
}

/** Full-screen frame: background, system bar insets, title bar. MainActivity's root adds the keyboard inset. */
@Composable
fun WolfScreen(
    title: String,
    onBack: () -> Unit,
    background: Color = NightBg,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxSize().background(background).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") }
            Text(title.uppercase(), Modifier.weight(1f), style = display(24.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        content()
    }
}

/** Large text that shrinks until it fits, so long exercise names stay readable. */
@Composable
fun FitDisplayText(
    text: String, max: TextUnit, modifier: Modifier = Modifier,
    min: TextUnit = 28.sp, maxLines: Int = 2, color: Color = TextPrimary
) {
    var size by remember(text, max) { mutableStateOf(max) }
    Text(
        text.uppercase(), modifier, color = color, style = display(size),
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow && size > min) size = (size.value - 2f).sp }
    )
}

@Composable
fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(NightRaised))

@Composable
fun KeepScreenOn() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}
