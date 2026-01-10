package com.example.MashEmergency

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun RoleScreen(
    onUser: () -> Unit,
    onAdmin: () -> Unit
) {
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
            onClick = onUser,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Обычный пользователь")
        }

        Spacer(Modifier.height(16.dp))

        Button(
            onClick = onAdmin,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Администратор")
        }
    }
}
