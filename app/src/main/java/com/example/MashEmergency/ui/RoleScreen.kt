package com.example.MashEmergency

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun RoleScreen(
    dataStoreHelper: DataStoreHelper,
    onUser: () -> Unit,
    onAdmin: () -> Unit
) {
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Выберите роль", style = MaterialTheme.typography.titleLarge)

        Spacer(Modifier.height(32.dp))

        Button(
            onClick = {
                scope.launch {
                    dataStoreHelper.saveRole("user")
                    onUser()
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Обычный пользователь")
        }

        Spacer(Modifier.height(16.dp))

        Button(
            onClick = {
                scope.launch {
                    // тут можно просто перейти на логин, но полезно сбросить роль,
                    // чтобы “не залипало” admin, если логин не пройдёт
                    dataStoreHelper.saveRole("user")
                    onAdmin()
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Администратор")
        }
    }
}