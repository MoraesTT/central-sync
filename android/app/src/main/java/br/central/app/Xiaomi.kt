package br.central.app

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process

/** O HyperOS/MIUI tem três chaves próprias. Sem elas, o bloqueio e o alarme podem não aparecer, e nada avisa. */
object Xiaomi {
    const val INICIO = 10008
    const val BLOQUEADA = 10020
    const val JANELAS = 10021

    val eh = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

    /** null = este aparelho não deixa ler; aí a pessoa confirma na mão. */
    @SuppressLint("DiscouragedPrivateApi")
    fun ligada(c: Context, op: Int): Boolean? = try {
        val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        (m.invoke(c.getSystemService(AppOpsManager::class.java), op, Process.myUid(), c.packageName) as Int) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { null }

    fun permissoes(c: Context): Intent = Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", c.packageName)
    fun inicio(): Intent = Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
}
