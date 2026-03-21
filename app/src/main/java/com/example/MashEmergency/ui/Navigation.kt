package com.example.MashEmergency

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable


@Composable
fun AppNavHost(
    navController: NavHostController,
    dataStoreHelper: DataStoreHelper
) {
    NavHost(
        navController = navController,
        startDestination = "role"
    ) {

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
