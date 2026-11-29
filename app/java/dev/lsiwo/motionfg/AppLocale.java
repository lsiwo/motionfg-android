package dev.lsiwo.motionfg;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

import java.util.Locale;

/** Per-app locale support for Android 11-12, where the platform app-locale API is unavailable. */
final class AppLocale {
    static final String LANGUAGE = "app_language";

    private AppLocale() { }

    static Context wrap(Context base) {
        if (Build.VERSION.SDK_INT >= 33) return base;
        String tag = base.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(LANGUAGE, "");
        if (tag == null || tag.isEmpty()) return base;
        Locale locale = Locale.forLanguageTag(tag);
        if (locale.getLanguage().isEmpty()) return base;
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.setLocale(locale);
        configuration.setLayoutDirection(locale);
        return base.createConfigurationContext(configuration);
    }

    static void setLanguage(Context context, String tag) {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                .putString(LANGUAGE, tag == null ? "" : tag)
                .apply();
    }
}
