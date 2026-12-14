package app.couchtv.launcher

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Whether couch-tv holds the TV's home role, and whether the TV is a Google TV (where the TV's own launcher
 * can still win the Home key, so the Home button watch does the work). It never switches off or removes the
 * TV's own launcher.
 */
object HomeRole {
    private const val GOOGLE_TV_LAUNCHER = "com.google.android.apps.tv.launcherx"

    /** Google TV (the Google TV launcher is installed). Plain Android TV and the makers' own homes are not. */
    fun googleTv(c: Context): Boolean = try {
        c.packageManager.getPackageInfo(GOOGLE_TV_LAUNCHER, 0); true
    } catch (e: Exception) { false }

    /** Whether couch-tv is the home the Home key opens right now. */
    fun held(c: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = c.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) return rm.isRoleHeld(RoleManager.ROLE_HOME)
        }
        val ri = c.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        return ri?.activityInfo?.packageName == c.packageName
    }
}
