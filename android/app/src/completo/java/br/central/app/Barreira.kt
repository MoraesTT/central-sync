package br.central.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

object Barreira {
    fun ligada(c: Context): Boolean {
        val s = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return s.split(':').any { ComponentName.unflattenFromString(it) == ComponentName(c, BarreiraService::class.java) }
    }
}

/** Sai do Reels/Shorts assim que o vídeo ocupa a tela; o resto do app continua funcionando. */
class BarreiraService : AccessibilityService() {
    // Mudam quando o Instagram ou o YouTube mudam a tela por dentro: se parar de barrar, é aqui.
    private val alvos = mapOf(
        "com.instagram.android" to listOf("clips_viewer_view_pager"),
        "com.google.android.youtube" to listOf("reel_recycler", "reel_player_page_container", "reel_watch_player"),
    )
    private var ultima = 0L
    private val recentes = ArrayDeque<Long>()

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val f = Dados.config.freio
        val agora = SystemClock.elapsedRealtime()
        if (!f.ligado || !f.barrarReels || agora - ultima < 800) return
        val raiz = rootInActiveWindow ?: return
        val pkg = raiz.packageName?.toString() ?: return
        val ids = alvos[pkg] ?: return
        val tela = Rect().also { raiz.getBoundsInScreen(it) }
        val aberto = ids.any { id ->
            raiz.findAccessibilityNodeInfosByViewId("$pkg:id/$id").any { n ->
                // A faixa de Shorts da tela inicial usa os mesmos nomes; só conta o que cobre a tela.
                val r = Rect().also { n.getBoundsInScreen(it) }
                n.isVisibleToUser && r.intersect(tela) && r.height() >= tela.height() * 0.7
            }
        }
        if (!aberto) return
        ultima = agora
        recentes.addLast(agora); while (agora - recentes.first() > 4000) recentes.removeFirst()
        Log.i("Central", "barrado $pkg")
        if (recentes.size >= 3) { recentes.clear(); performGlobalAction(GLOBAL_ACTION_HOME) } else performGlobalAction(GLOBAL_ACTION_BACK)
        Dados.contar("reels")
        Toast.makeText(this, "Vídeo curto barrado", Toast.LENGTH_SHORT).show()
    }
}
