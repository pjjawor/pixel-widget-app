package com.pixelwidget.system

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings

/** Osobne zgody Xiaomi / HyperOS, których Android nie zna. */
object Xiaomi {
    fun isXiaomi() = Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.equals("Redmi", true) || Build.BRAND.equals("POCO", true)

    /**
     * Uprawnienia HyperOS/MIUI (AppOps): 10021 = „Wyświetlanie wyskakujących okien w tle”,
     * 10020 = „Wyświetlanie na ekranie blokady”. null = nie da się sprawdzić.
     */
    fun miuiAllowed(ctx: Context, op: Int): Boolean? {
        if (!isXiaomi()) return null
        return try {
            val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
            (m.invoke(ops, op, Process.myUid(), ctx.packageName) as Int) == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) { null }
    }

    const val MIUI_BG_START = 10021

    const val MIUI_LOCKSCREEN = 10020

    /** HyperOS/MIUI: ekran „Inne uprawnienia” Pixel Widget (okna w tle, ekran blokady). */
    fun miuiPermissionIntents(ctx: Context): List<Intent> = listOf(
        Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            .putExtra("extra_pkgname", ctx.packageName),
        Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.AppPermissionsEditorActivity")
            .putExtra("extra_pkgname", ctx.packageName),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName)),
    )

    fun miuiAutostartIntents(): List<Intent> = listOf(
        Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
    )
}
