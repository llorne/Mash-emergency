package com.example.MashEmergency


import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

@Composable
fun MainScreen(dataStoreHelper: DataStoreHelper) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        address = dataStoreHelper.getAddress().first()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Ваш адрес: $address",
            style = MaterialTheme.typography.titleMedium
        )


        Button(
            onClick = { /* TODO: Подтвердить тревогу */ },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Подтвердить получение")
        }
    }
    @Composable
    fun MainScreen(dataStoreHelper: DataStoreHelper) {

        var address by remember { mutableStateOf("") }
        var role by remember { mutableStateOf("user") }

        LaunchedEffect(true) {
            dataStoreHelper.getAddress().collect { address = it }
            dataStoreHelper.getRole.collect { role = it }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text("Ваш адрес:", style = MaterialTheme.typography.titleLarge)
            Text(address)

            Spacer(Modifier.height(32.dp))

            if (role == "admin") {
                Button(
                    onClick = { /* отправить тревогу */ },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Отправить тревогу")
                }
            }
        }
    }

}
