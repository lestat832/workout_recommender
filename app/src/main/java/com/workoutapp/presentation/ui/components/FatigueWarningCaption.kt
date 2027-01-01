package com.workoutapp.presentation.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.workoutapp.R
import com.workoutapp.presentation.ui.theme.Moon
import com.workoutapp.presentation.ui.theme.NightSurface

/**
 * Passive fatigue warning caption displayed above exercise list on workout screens.
 * Renders nothing if [warning] is null or blank.
 */
@Composable
fun FatigueWarningCaption(
    warning: String?,
    modifier: Modifier = Modifier
) {
    if (warning.isNullOrBlank()) return
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).background(NightSurface),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(Moon))
        Icon(painterResource(R.drawable.ic_warning), null, Modifier.padding(start = 12.dp).size(20.dp), tint = Moon)
        Text(warning, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
