package dev.odinseye.app

import android.content.Context
import android.content.Intent
import android.provider.Telephony

enum class Level { OFF, ASK, ALLOW }

/** What the user lets the model use. Android's own permissions still apply. */
class Access(private val context: Context) {
    private val preferences = context.getSharedPreferences("access", Context.MODE_PRIVATE)

    fun level(sense: Sense): Level = preferences.getString("sense_${sense.name}", null)?.let(Level::valueOf)
        ?: if (!startsOn) Level.OFF else if (isAuto && sense.canBeAuto) Level.ALLOW else sense.startLevel

    /** Applies to the senses whose level the user has not set. */
    var startsOn: Boolean
        get() = preferences.getBoolean("startsOn", true)
        set(value) = preferences.edit().putBoolean("startsOn", value).apply()

    /** Asks less, for the senses whose level the user has not set. */
    var isAuto: Boolean
        get() = preferences.getBoolean("isAuto", false)
        set(value) = preferences.edit().putBoolean("isAuto", value).apply()

    fun setLevel(sense: Sense, level: Level) =
        preferences.edit().putString("sense_${sense.name}", level.name).apply()

    /** Neither the screen nor the notifications of these apps are ever sent. */
    fun isPrivate(app: String): Boolean {
        if (isAlwaysPrivate(app)) return true
        val chosen = "private_$app"
        if (preferences.contains(chosen)) return preferences.getBoolean(chosen, true)
        if (app == Telephony.Sms.getDefaultSmsPackage(context)) return true // Codes from banks arrive there.
        val names = "$app ${label(app)}".lowercase()
        return SENSITIVE.any { it in names }
    }

    fun setPrivate(app: String, isPrivate: Boolean) =
        preferences.edit().putBoolean("private_$app", isPrivate).apply()

    fun label(app: String): String = try {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() }
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        app
    }

    /** Apps with an icon, by name. */
    fun apps(): Map<String, String> = context.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .associate { it.loadLabel(context.packageManager).toString() to it.activityInfo.packageName }
        .filterValues { !isAlwaysPrivate(it) }
        .toSortedMap(String.CASE_INSENSITIVE_ORDER)

    companion object {
        private val PROTECTED = listOf("com.android.systemui", "com.tailscale.ipn", "permissioncontroller", "packageinstaller")
        private val VIEW_ONLY = listOf("dev.odinseye.app", "com.android.settings")
        private val SENSITIVE = listOf(
            "bank", "banc", "bbva", "santander", "caixa", "revolut", "com.ing.", "n26", "paypal", "wallet", "bizum",
            "traderepublic", "broker", "binance", "coinbase", "metamask", "authenticator", "bitwarden", "1password",
            "onepassword", "lastpass", "dashlane", "keepass",
        )

        fun isAlwaysPrivate(app: String) = PROTECTED.any { it in app }

        /** Never touched, whatever the level: the model must not approve its own requests or change permissions. */
        fun isViewOnly(app: String) = VIEW_ONLY.any { it in app }
    }
}
