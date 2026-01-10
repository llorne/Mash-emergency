package com.example.MashEmergency

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddressInputScreen(
    dataStoreHelper: DataStoreHelper,
    onAddressSaved: () -> Unit
) {
    val allSuggestions = listOf(
        "3-я Нововатутинская",
        "Ленинградский пр-т",
        "Тверская ул.",
        "Арбат ул.",
        "Садовая ул."
    )

    var street by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var showDialog by remember { mutableStateOf(false) }

    var entrance by remember { mutableStateOf("") }
    var floor by remember { mutableStateOf("") }
    var apartment by remember { mutableStateOf("") }

    val scope = rememberCoroutineScope()

    val filteredSuggestions = allSuggestions.filter { it.startsWith(street, ignoreCase = true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Введите улицу", style = MaterialTheme.typography.titleLarge)

        Spacer(Modifier.height(16.dp))

        // TextField с выпадающим списком подсказок
        Column {
            TextField(
                value = street,
                onValueChange = {
                    street = it
                    expanded = it.isNotEmpty()
                },
                label = { Text("Улица") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            DropdownMenu(
                expanded = expanded && filteredSuggestions.isNotEmpty(),
                onDismissRequest = { expanded = false },
                modifier = Modifier.fillMaxWidth()
            ) {
                filteredSuggestions.forEach { suggestion ->
                    DropdownMenuItem(
                        text = { Text(suggestion) },
                        onClick = {
                            street = suggestion
                            expanded = false
                            showDialog = true
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        Button(
            onClick = {
                if (street.isNotBlank()) {
                    showDialog = true
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Далее")
        }
    }

    // Диалог для уточнения подъезда, этажа и квартиры
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("Уточните адрес") },
            text = {
                Column {
                    TextField(
                        value = entrance,
                        onValueChange = { entrance = it },
                        label = { Text("Подъезд") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    TextField(
                        value = floor,
                        onValueChange = { floor = it },
                        label = { Text("Этаж") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    TextField(
                        value = apartment,
                        onValueChange = { apartment = it },
                        label = { Text("Квартира") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    showDialog = false
                    scope.launch {
                        val fullAddress = "$street, подъезд $entrance, этаж $floor, кв. $apartment"
                        dataStoreHelper.saveAddress(fullAddress)
                        onAddressSaved()
                    }
                }) {
                    Text("Сохранить")

                }
            },
            dismissButton = {
                Button(onClick = { showDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }
}
