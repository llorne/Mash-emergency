package com.example.MashEmergency

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.navigation.compose.rememberNavController
import com.example.MashEmergency.ui.theme.MashEmergencyTheme



class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.yandex.mapkit.MapKitFactory.setApiKey("d632b0dd-9e58-4c98-bc88-a634adb61dfd")
        com.yandex.mapkit.MapKitFactory.initialize(this)

        val dataStoreHelper = DataStoreHelper(applicationContext)

        setContent {
            MashEmergencyTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    val navController = rememberNavController()
                    AppNavHost(navController = navController, dataStoreHelper = dataStoreHelper)
                }
            }
        }

    }
    override fun onStart() {
        super.onStart()
        com.yandex.mapkit.MapKitFactory.getInstance().onStart()
    }

    override fun onStop() {
        com.yandex.mapkit.MapKitFactory.getInstance().onStop()
        super.onStop()
    }
}

