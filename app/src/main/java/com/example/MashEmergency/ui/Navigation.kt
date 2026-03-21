package com.example.MashEmergency

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import kotlinx.coroutines.flow.first

@Composable
fun AppNavHost(
    navController: NavHostController,
    dataStoreHelper: DataStoreHelper
) {
    NavHost(
        navController = navController,
        startDestination = "bootstrap"
    ) {

        composable("bootstrap") {
            LaunchedEffect(Unit) {
                val savedAddress = dataStoreHelper.getAddress().first()

                val target = if (savedAddress.isNotBlank()) {
                    "main"
                } else {
                    "role"
                }

                navController.navigate(target) {
                    popUpTo("bootstrap") { inclusive = true }
                }
            }
        }

        composable("role") {
            RoleScreen(
                dataStoreHelper = dataStoreHelper,
                onUser = {
                    navController.navigate("address") {
                        popUpTo("role") { inclusive = true }
                    }
                },
                onAdmin = {
                    navController.navigate("admin_login")
                }
            )
        }

        composable("admin_login") {
            AdminLoginScreen(
                dataStoreHelper = dataStoreHelper,
                onAdminLogged = {
                    navController.navigate("main") {
                        popUpTo("role") { inclusive = true }
                    }
                }
            )
        }

        composable("address") {
            AddressInputScreen(
                dataStoreHelper = dataStoreHelper,
                onAddressSaved = {
                    navController.navigate("main") {
                        popUpTo("address") { inclusive = true }
                    }
                }
            )
        }

        composable("main") {
            MainScreen(dataStoreHelper = dataStoreHelper)
        }
    }
}