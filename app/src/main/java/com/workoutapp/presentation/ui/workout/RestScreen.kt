package com.workoutapp.presentation.ui.workout

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.workoutapp.R
import com.workoutapp.domain.usecase.RestTimer
import com.workoutapp.presentation.ui.components.*
import com.workoutapp.presentation.ui.theme.*
import kotlinx.coroutines.delay

@Composable
fun RestScreen(
    rest: RestTimer, nextTitle: String, nextTarget: String, startLabel: String, message: String?,
    onAdjust: (Long) -> Unit, onDone: () -> Unit
) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var buzzed by rememberSaveable(rest.endsAt) { mutableStateOf(false) }
    LaunchedEffect(rest.endsAt) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            if (rest.remainingMs(now) == 0L) {
                if (!buzzed) { buzzed = true; buzz(context) }
                break
            }
            delay(200)
        }
    }
    KeepScreenOn()
    BackHandler(onBack = onDone)

    WolfScreen("Rest", onDone, background = NightSurface) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val short = maxHeight < 480.dp
            // Sideways there is only room for the time. The button below still names the next set.
            val showNext = maxHeight >= 240.dp
            Column(
                Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = if (short) 8.dp else 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (short) 12.dp else 32.dp)
            ) {
                // Measured after the text, so on a small phone the moon shrinks and the next set stays readable.
                BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                    MoonDial(rest.remainingMs(now), rest.totalMs, min(340.dp, min(maxWidth, maxHeight)))
                }
                if (showNext) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(nextTitle, color = TextMuted, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    FitDisplayText(nextTarget, 58.sp, maxLines = 1)
                }
            }
        }
        MessageStrip(message)
        Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // At zero there is nothing left to take off, and restarting the timer would vibrate again.
                PanelButton("− 15 sec", { onAdjust(-15_000) }, Modifier.weight(1f), height = 56.dp, enabled = rest.remainingMs(now) > 0)
                PanelButton("+ 15 sec", { onAdjust(15_000) }, Modifier.weight(1f), height = 56.dp)
            }
            WolfButton(startLabel, onDone, Modifier.fillMaxWidth(), height = 64.dp)
        }
    }
}

@Composable
private fun MoonDial(remaining: Long, total: Long, size: Dp) {
    val seconds = ((remaining + 999) / 1000).toInt()
    Box(
        Modifier.size(size).drawBehind {
            val stroke = Stroke(6.dp.toPx())
            val inset = 3.dp.toPx()
            drawCircle(NightRaised, radius = this.size.minDimension / 2 - inset, style = stroke)
            drawArc(
                WolfBlue, -90f, 360f * (remaining.toFloat() / total.coerceAtLeast(1)), false,
                topLeft = Offset(inset, inset), size = Size(this.size.width - inset * 2, this.size.height - inset * 2), style = stroke
            )
        },
        contentAlignment = Alignment.Center
    ) {
        Image(painterResource(R.drawable.moon), null, Modifier.fillMaxSize().padding(size / 17).clip(CircleShape))
        // Sized from the moon and not the system text size, so the time never runs past its edge.
        val time = "%d:%02d".format(seconds / 60, seconds % 60)
        // TalkBack speaks up once, when the rest is over, and not every second.
        val spoken = Modifier.semantics {
            contentDescription = if (seconds == 0) "Rest is over" else "$time left"
            if (seconds == 0) liveRegion = LiveRegionMode.Polite
        }
        Text(time, spoken, style = display(with(LocalDensity.current) { (size * 0.33f).toSp() }), color = Ink, maxLines = 1)
    }
}

/** Vibrates as an alarm, which is what a timer is. Without that, turning touch vibration off can silence it. */
@Suppress("DEPRECATION")
private fun buzz(context: Context) {
    val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
    val pattern = longArrayOf(0, 250, 150, 250)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        return
    }
    val alarm = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1), alarm)
    else vibrator.vibrate(pattern, -1, alarm)
}
