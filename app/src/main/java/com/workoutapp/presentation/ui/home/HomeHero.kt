package com.workoutapp.presentation.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.workoutapp.R
import com.workoutapp.domain.model.Gym
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.WeekDay
import com.workoutapp.presentation.ui.components.*
import com.workoutapp.presentation.ui.theme.*
import java.text.DateFormatSymbols
import java.util.Calendar

fun workoutTitle(workout: Workout): String = when (workout.format) {
    WorkoutFormat.EMOM -> "Pack Run, EMOM"
    WorkoutFormat.AMRAP -> "Pack Run, AMRAP"
    WorkoutFormat.STRENGTH -> FullBody.title(FullBody.done(workout))
}

/** "Week 2 of 4 · Volume phase · Build up" reads better as "Week 2 of 4: build up". */
fun shortPhase(label: String): String {
    val parts = label.split(" · ")
    return if (parts.size < 2) label else "${parts.first()}: ${parts.last().replaceFirstChar { it.lowercase() }}"
}

@Composable
fun HomeHero(
    date: String, title: String, detail: String, phase: String?, hint: String?,
    canStart: Boolean, stravaConnected: Boolean,
    onStart: () -> Unit, onSwitch: (() -> Unit)?, onTitleTap: () -> Unit, onSettings: () -> Unit,
    settingsMenu: @Composable () -> Unit
) {
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(470.dp).background(NightSurface).clipToBounds()) {
            Image(
                painterResource(R.drawable.wolf_howling_splash), null,
                Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).offset(y = (-34).dp).aspectRatio(1024f / 1536f), contentScale = ContentScale.FillWidth
            )
            Box(
                Modifier.fillMaxWidth().height(120.dp).align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(0f to Color.Transparent, 0.8f to NightBg))
            )
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "FORTIS LUPUS", Modifier.clickable(onClick = onTitleTap).padding(vertical = 12.dp),
                style = display(24.sp).copy(letterSpacing = 1.sp)
            )
            Spacer(Modifier.weight(1f))
            Box {
                WolfIconButton(R.drawable.ic_gear, if (stravaConnected) "Settings, Strava connected" else "Settings", onSettings)
                if (stravaConnected) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(8.dp).background(StravaOrange, CircleShape))
                settingsMenu()
            }
        }
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 402.dp)) {
            Text(date, style = MaterialTheme.typography.titleSmall, color = Moon)
            Spacer(Modifier.height(8.dp))
            FitDisplayText(title, 58.sp, maxLines = 1)
            Spacer(Modifier.height(8.dp))
            Text(detail, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
            phase?.let { Text(shortPhase(it), color = TextMuted, style = MaterialTheme.typography.bodyMedium) }
            hint?.takeIf { it.isNotBlank() }?.let {
                Text(it, Modifier.padding(top = 4.dp), color = Moon, style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                WolfButton("Begin the hunt", onStart, Modifier.weight(1f), enabled = canStart)
                onSwitch?.let { QuietButton("Switch", it, enabled = canStart) }
            }
        }
    }
}

@Composable
fun GymSwitch(gyms: List<Gym>, selectedId: Long?, onSelect: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth().background(NightSurface).selectableGroup()) {
        gyms.forEach { gym ->
            val on = gym.id == selectedId
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).background(if (on) NightRaised else NightSurface)
                    .selectable(selected = on, onClick = { onSelect(gym.id) }, role = Role.Tab),
                contentAlignment = Alignment.Center
            ) { Text(gym.name, style = MaterialTheme.typography.labelLarge, color = if (on) TextPrimary else TextMuted) }
        }
    }
}

/** One spoken label per day, such as "Wednesday 30, today, trained". The strip always runs Monday to Sunday. */
internal fun dayLabel(index: Int, day: WeekDay): String {
    val calendarDay = if (index == 6) Calendar.SUNDAY else index + Calendar.MONDAY
    val name = DateFormatSymbols.getInstance().weekdays[calendarDay]
    return listOfNotNull("$name ${day.dayOfMonth}", if (day.isToday) "today" else null, if (day.trained) "trained" else null).joinToString(", ")
}

@Composable
fun WeekMoons(week: List<WeekDay>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        week.forEachIndexed { index, day ->
            val label = dayLabel(index, day)
            Column(
                Modifier.clearAndSetSemantics { contentDescription = label },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(day.letter, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                val ring = if (day.isToday) WolfBlue else NightRaised
                Box(
                    Modifier.size(38.dp)
                        .background(if (day.trained) Moon else Color.Transparent, CircleShape)
                        .border(2.dp, if (day.trained && !day.isToday) Moon else ring, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "${day.dayOfMonth}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        color = when { day.trained -> Ink; day.isToday -> TextPrimary; else -> TextMuted }
                    )
                }
            }
        }
    }
}
