package ch.lkmc.bangnidraw.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile

/** Opens the settings file. Apart from [Prefs] because iOS opens it by path. */
internal fun createPreferencesDataStore(
    context: Context,
    name: String,
    corruptionHandler: ReplaceFileCorruptionHandler<Preferences>,
): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    corruptionHandler = corruptionHandler,
    produceFile = { context.preferencesDataStoreFile(name) },
)
