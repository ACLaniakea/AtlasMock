package dev.aclaniakea.atlasmock.util

import android.content.Context
import dev.aclaniakea.atlasmock.model.AppLanguage

object AppLanguageResolver {
    fun isEnglish(context: Context): Boolean {
        val saved = context.getSharedPreferences("atlas_mock_preferences", Context.MODE_PRIVATE)
            .getString("language", AppLanguage.SYSTEM.name)
        return when (runCatching { AppLanguage.valueOf(saved ?: AppLanguage.SYSTEM.name) }.getOrDefault(AppLanguage.SYSTEM)) {
            AppLanguage.ENGLISH -> true
            AppLanguage.CHINESE -> false
            AppLanguage.SYSTEM -> context.resources.configuration.locales[0]?.language == "en"
        }
    }

    fun text(context: Context, chinese: String, english: String): String =
        if (isEnglish(context)) english else chinese
}
