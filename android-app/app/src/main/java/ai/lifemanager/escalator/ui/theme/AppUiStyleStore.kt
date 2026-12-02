package ai.lifemanager.escalator.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide reactive holder for the selected [AppUiStyle], backed by SharedPreferences so
 * MainActivity, VoiceInteractionSession overlays, and full-screen reminders switch live together.
 */
object AppUiStyleStore {
    private const val PREFS_NAME = "assistant_ui_style"
    private const val KEY_STYLE = "selected_ui_style"

    private val _style = MutableStateFlow(AppUiStyle.FOCUS)
    val style: StateFlow<AppUiStyle> = _style.asStateFlow()

    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            // Locked to Focus while Obsidian and Paper are hidden (P-58).
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getString(KEY_STYLE, null) != AppUiStyle.FOCUS.storageKey) {
                prefs.edit().putString(KEY_STYLE, AppUiStyle.FOCUS.storageKey).apply()
            }
            _style.value = AppUiStyle.FOCUS
            initialized = true
        }
    }

    fun observe(context: Context): StateFlow<AppUiStyle> {
        init(context)
        return style
    }

    fun current(context: Context): AppUiStyle {
        init(context)
        return _style.value
    }

    fun select(context: Context, @Suppress("UNUSED_PARAMETER") newStyle: AppUiStyle) {
        synchronized(this) {
            initialized = true
            _style.value = AppUiStyle.FOCUS
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STYLE, AppUiStyle.FOCUS.storageKey)
                .apply()
        }
    }

    fun resetForTest(style: AppUiStyle = AppUiStyle.FOCUS) {
        synchronized(this) {
            initialized = false
            _style.value = style
        }
    }
}
