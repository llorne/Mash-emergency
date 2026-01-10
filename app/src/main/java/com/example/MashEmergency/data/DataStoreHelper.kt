package com.example.MashEmergency



import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore by preferencesDataStore("user_prefs")

class DataStoreHelper(private val context: Context) {
    private val ADDRESS_KEY = stringPreferencesKey("address")

    fun getAddress(): Flow<String> =
        context.dataStore.data.map { prefs -> prefs[ADDRESS_KEY] ?: "" }

    suspend fun saveAddress(address: String) {
        context.dataStore.edit { prefs -> prefs[ADDRESS_KEY] = address }
    }

    private val ROLE = stringPreferencesKey("role")

    suspend fun saveRole(role: String) {
        context.dataStore.edit { it[ROLE] = role }
    }

    val getRole: Flow<String> =
        context.dataStore.data.map { it[ROLE] ?: "user" }

}
