package com.example.MashEmergency.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.MashEmergency.domain.AddressDetails

@Composable
fun AddressDetailsDialog(
    initial: AddressDetails,
    onDismiss: () -> Unit,
    onSave: (AddressDetails) -> Unit
) {
    var entrance by remember { mutableStateOf(initial.entrance) }
    var floor by remember { mutableStateOf(initial.floor) }
    var apartment by remember { mutableStateOf(initial.apartment) }
    var comment by remember { mutableStateOf(initial.comment) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Уточнить адрес") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = entrance,
                    onValueChange = { entrance = it },
                    label = { Text("Подъезд") },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = floor,
                    onValueChange = { floor = it },
                    label = { Text("Этаж") },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = apartment,
                    onValueChange = { apartment = it },
                    label = { Text("Квартира") },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it },
                    label = { Text("Комментарий") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        AddressDetails(
                            entrance = entrance.trim(),
                            floor = floor.trim(),
                            apartment = apartment.trim(),
                            comment = comment.trim()
                        )
                    )
                }
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}