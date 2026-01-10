package com.example.MashEmergency

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.MashEmergency.DataStoreHelper
import kotlinx.coroutines.launch

@Composable
fun AdminLoginScreen(
    dataStoreHelper: DataStoreHelper,
    onAdminLogged: () -> Unit
) {
    var key by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text("Вход администратора", style = MaterialTheme.typography.titleLarge)

        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = key,
            onValueChange = { key = it; error = false },
            label = { Text("Введите ключ доступа") },
            modifier = Modifier.fillMaxWidth(),
            isError = error
        )

        if (error) {
            Text("Неверный ключ!", color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(24.dp))

        Button(
            onClick = {
                if (key == "1") {
                    scope.launch {
                        dataStoreHelper.saveRole("admin")
                        dataStoreHelper.saveAddress("Арбат")

                        onAdminLogged()
                    }
                } else {
                    error = true
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Войти")
        }
    }
}
