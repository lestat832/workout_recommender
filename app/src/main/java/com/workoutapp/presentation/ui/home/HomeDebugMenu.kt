package com.workoutapp.presentation.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.workoutapp.presentation.viewmodel.HomeViewModel
import com.workoutapp.presentation.viewmodel.ImportState

@Composable
fun HomeDebugMenu(viewModel: HomeViewModel, importState: ImportState, dateOffset: Int, onDateOffset: (Int) -> Unit, onPickCsv: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                "Debug Menu (Testing Only)",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            
            Spacer(modifier = Modifier.height(8.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Date Offset: $dateOffset days",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                
                Row {
                    TextButton(
                        onClick = {
                            onDateOffset(0)
                        }
                    ) {
                        Text("Reset")
                    }
                    
                    TextButton(
                        onClick = {
                            onDateOffset(dateOffset + 1)
                        }
                    ) {
                        Text("+1 Day")
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            Divider()
            Spacer(modifier = Modifier.height(16.dp))
            
            // Import Marc's Workouts - Primary Action
            Button(
                onClick = {
                    viewModel.importMarcWorkouts()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = importState !is ImportState.Loading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Import",
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    if (importState is ImportState.Loading) 
                        "Importing Marc's Workouts..." 
                    else 
                        "Import Marc's Workouts (133)"
                )
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            Divider()
            Spacer(modifier = Modifier.height(16.dp))
            
            // Import Strong Data section
            Text(
                "Import Other Strong Data",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            
            Spacer(modifier = Modifier.height(8.dp))
            
            OutlinedButton(
                onClick = {
                    onPickCsv()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = importState !is ImportState.Loading
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Import",
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    if (importState is ImportState.Loading) 
                        "Importing..." 
                    else 
                        "Select CSV File to Import"
                )
            }
            
            // Show import status
            when (importState) {
                is ImportState.Loading -> {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                else -> {}
            }
            
            // Auto-import status and reset
            if (com.workoutapp.BuildConfig.ENABLE_DEBUG_DATA_IMPORT) {
                Spacer(modifier = Modifier.height(16.dp))
                Divider()
                Spacer(modifier = Modifier.height(16.dp))
                
                Text(
                    "Auto-Import Status",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                
                Spacer(modifier = Modifier.height(8.dp))
                
                val isImported = viewModel.isDebugDataImported()
                Text(
                    if (isImported) 
                        "✓ Debug data has been auto-imported (132 workouts)" 
                    else 
                        "Debug data not yet imported",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                
                Spacer(modifier = Modifier.height(8.dp))
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.resetDebugDataImport()
                        },
                        enabled = isImported
                    ) {
                        Text("Reset Import Flag")
                    }
                    
                    OutlinedButton(
                        onClick = {
                            viewModel.reimportDebugData()
                        }
                    ) {
                        Text("Force Re-import")
                    }
                }
            }
        }
    }
}

@Composable
fun ImportResultDialog(importState: ImportState, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = {
            onDismiss()
        },
        title = {
            Text(
                text = when (importState) {
                    is ImportState.Success -> "Import Successful"
                    is ImportState.Error -> "Import Failed"
                    else -> "Import Status"
                }
            )
        },
        text = {
            when (val state = importState) {
                is ImportState.Success -> {
                    Column {
                        Text("Successfully imported your Strong workout data!")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("• Total workouts: ${state.result.totalWorkouts}")
                        Text("• Imported workouts: ${state.result.importedWorkouts}")
                        Text("• New exercises created: ${state.result.newExercises}")
                        Text("• Mapped exercises: ${state.result.mappedExercises}")
                    
                        if (state.result.errors.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "Some issues occurred:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            state.result.errors.take(3).forEach { error ->
                                Text(
                                    "• $error",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
                is ImportState.Error -> {
                    Text(state.message)
                }
                else -> {}
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                }
            ) {
                Text("OK")
            }
        }
    )
}
