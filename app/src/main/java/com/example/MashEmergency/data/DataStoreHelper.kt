package com.example.MashEmergency

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.MashEmergency.domain.AddressDetails
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "user_prefs")

class DataStoreHelper(private val context: Context) {

    companion object {
        private val ADDRESS_KEY = stringPreferencesKey("address")
        private val ROLE_KEY = stringPreferencesKey("role")

        private val ENTRANCE_KEY = stringPreferencesKey("entrance")
        private val FLOOR_KEY = stringPreferencesKey("floor")
        private val APARTMENT_KEY = stringPreferencesKey("apartment")
        private val ADDRESS_COMMENT_KEY = stringPreferencesKey("address_comment")
    }

    val getAddress: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[ADDRESS_KEY] ?: ""
    }

    val getRole: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[ROLE_KEY] ?: "user"
    }

    fun getAddressDetails(): Flow<AddressDetails> {
        return context.dataStore.data.map { prefs ->
            AddressDetails(
                entrance = prefs[ENTRANCE_KEY] ?: "",
                floor = prefs[FLOOR_KEY] ?: "",
                apartment = prefs[APARTMENT_KEY] ?: "",
                comment = prefs[ADDRESS_COMMENT_KEY] ?: ""
            )
        }
    }

    suspend fun saveAddress(address: String) {
        context.dataStore.edit { prefs ->
            prefs[ADDRESS_KEY] = address
        }
    }

    suspend fun saveRole(role: String) {
        context.dataStore.edit { prefs ->
            prefs[ROLE_KEY] = role
        }
    }

    suspend fun saveAddressDetails(details: AddressDetails) {
        context.dataStore.edit { prefs ->
            prefs[ENTRANCE_KEY] = details.entrance
            prefs[FLOOR_KEY] = details.floor
            prefs[APARTMENT_KEY] = details.apartment
            prefs[ADDRESS_COMMENT_KEY] = details.comment
        }
    }

    suspend fun clearAddressDetails() {
        context.dataStore.edit { prefs ->
            prefs[ENTRANCE_KEY] = ""
            prefs[FLOOR_KEY] = ""
            prefs[APARTMENT_KEY] = ""
            prefs[ADDRESS_COMMENT_KEY] = ""
        }
    }
}