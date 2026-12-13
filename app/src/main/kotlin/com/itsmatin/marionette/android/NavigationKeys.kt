package com.itsmatin.marionette.android

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object LibraryKey : NavKey

/** [computerId] is `null` for a new computer. */
@Serializable data class EditorKey(val computerId: String? = null) : NavKey

@Serializable data class SessionKey(val computerId: String) : NavKey

@Serializable data object SettingsKey : NavKey

@Serializable data object LicencesKey : NavKey
