package io.github.ilyasyoy.voicedictation.floating

import android.annotation.SuppressLint
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class CursorContextSetting(val enabled: Boolean, val disclosed: Boolean)

internal class CursorContextPreferences private constructor(initial: CursorContextSetting,
    private val persist: (CursorContextSetting) -> Boolean) {
    private val mutable = MutableStateFlow(initial)
    val state = mutable.asStateFlow()

    @Synchronized fun choose(enabled: Boolean): Boolean {
        val next = CursorContextSetting(enabled, true)
        if (!persist(next)) return false
        mutable.value = next
        return true
    }

    companion object {
        private var instance: CursorContextPreferences? = null
        @SuppressLint("UseKtx")
        @Synchronized fun get(context: Context): CursorContextPreferences {
            instance?.let { return it }
            val preferences = context.applicationContext.getSharedPreferences("cursor_context", Context.MODE_PRIVATE)
            val initial = runCatching {
                CursorContextSetting(preferences.getBoolean("enabled", true), preferences.getBoolean("disclosed", false))
            }.getOrDefault(CursorContextSetting(false, false))
            return CursorContextPreferences(initial) { setting ->
                runCatching {
                    preferences.edit().putBoolean("enabled", setting.enabled)
                        .putBoolean("disclosed", setting.disclosed).commit()
                }.getOrDefault(false)
            }.also { instance = it }
        }
    }
}
