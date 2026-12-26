package br.central.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import androidx.compose.ui.graphics.Color as Tinta

/** Toca em volume de alarme até a pessoa parar ou adiar (no máximo 10 min; depois adia sozinho). */
class AlarmeService : Service() {
    private var som: MediaPlayer? = null
    private var bipe: ToneGenerator? = null
    private var trava: PowerManager.WakeLock? = null
    private val h = Handler(Looper.getMainLooper())
    private var id = ""
    private var vez = 0
    private var alto = true

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            "parar" -> { encerrar(); return START_NOT_STICKY }
            "adiar" -> { adiar(1); return START_NOT_STICKY }
            "conferir" -> { Dados.item(id)?.let { Agenda.deNovo(this, it, 5, 0, conf = true) }; encerrar(); return START_NOT_STICKY }
        }
        val conf = i?.getBooleanExtra("conf", false) == true; vez = i?.getIntExtra("vez", 0) ?: 0
        val item = Dados.item(i?.getStringExtra("id"))
        id = item?.id ?: id
        val tela = PendingIntent.getActivity(this, 2, Intent(this, AlarmeActivity::class.java).setAction("$id:$conf").putExtra("id", id).putExtra("conf", conf).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun botao(a: String) = PendingIntent.getService(this, 0, Intent(this, AlarmeService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, Agenda.ALARMES).setSmallIcon(R.drawable.ic_aviso)
            .setContentTitle(if (conf) "Levantou mesmo?" else item?.titulo ?: "Alarme").setContentText(if (conf) "Sem resposta, o alarme toca de novo." else item?.texto)
            .setCategory(Notification.CATEGORY_ALARM).setOngoing(true)
            .setContentIntent(tela).setFullScreenIntent(tela, true)
            .apply { if (!conf && item?.codigo != true) { addAction(Notification.Action.Builder(null, "Adiar 10 min", botao("adiar")).build()); addAction(Notification.Action.Builder(null, "Parar", botao("parar")).build()) } }.build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) else startForeground(9, n)
        if (item == null) { encerrar(); return START_NOT_STICKY }
        h.removeCallbacksAndMessages(null)
        tocando = true; atual = this; alto = true
        if (conf) {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(600, VibrationEffect.DEFAULT_AMPLITUDE))
            // A página conta os mesmos 100 segundos e troca a tela sozinha.
            h.postDelayed({ startForegroundService(Intent(this, AlarmeService::class.java).putExtra("id", id)) }, 100_000L)
            return START_REDELIVER_INTENT
        }
        tocar()
        h.postDelayed({ if (vez < 6) adiar(vez + 1) else encerrar() }, 10 * 60_000L)
        return START_REDELIVER_INTENT
    }

    private fun tocar() {
        if (trava != null) return
        trava = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "central:alarme").apply { acquire(11 * 60_000L) }
        val attr = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 500), 0), attr)
        ligarSom(attr)
    }

    /** O toque do sistema pode falhar (logo depois de ligar o aparelho, por exemplo): aí vai o toque do app, depois um bipe, e tenta de novo. */
    private fun ligarSom(attr: AudioAttributes) {
        val doSistema = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val doApp = Uri.parse("android.resource://$packageName/${R.raw.toque}")
        for ((nome, uri) in listOf("sistema" to doSistema, "app" to doApp)) {
            if (uri == null) continue
            val m = MediaPlayer()
            try {
                m.setAudioAttributes(attr); m.setDataSource(this, uri); m.isLooping = true; m.prepare(); m.start(); som = m; volume(alto)
                bipe?.release(); bipe = null
                Log.i("Central", "alarme tocando som=true ($nome)")
                Diario.anotar("alarme com som ($nome)")
                return
            } catch (e: Exception) { Log.w("Central", "toque $nome falhou: $e"); Diario.anotar("toque $nome falhou, ${e.javaClass.simpleName}"); m.release() }
        }
        try { if (bipe == null) bipe = ToneGenerator(AudioManager.STREAM_ALARM, 100).apply { startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK) } } catch (e: Exception) { Log.w("Central", "bipe falhou: $e") }
        h.postDelayed({ ligarSom(attr) }, 3000)
    }

    /** Mais baixo enquanto a câmera procura o código. */
    private fun volume(sim: Boolean) { alto = sim; val v = if (sim) 1f else .2f; try { som?.setVolume(v, v) } catch (_: IllegalStateException) { } }

    private fun adiar(n: Int) { Dados.item(id)?.let { Agenda.deNovo(this, it, 10, n) }; encerrar() }

    private fun encerrar() {
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() {
        tocando = false; atual = null
        h.removeCallbacksAndMessages(null)
        som?.run { stop(); release() }; som = null
        bipe?.release(); bipe = null
        getSystemService(Vibrator::class.java)?.cancel()
        trava?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        @Volatile var tocando = false; private set
        private var atual: AlarmeService? = null
        fun volume(alto: Boolean) { atual?.run { h.post { volume(alto) } } }
    }
}

/** A tela do alarme é a da página. Se ela não abrir em poucos segundos, aparece a tela simples: ninguém fica preso com o som tocando. */
class AlarmeActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var simples: ComposeView
    private val h = Handler(Looper.getMainLooper())
    private var margens = 0 to 0
    private val vigia = object : Runnable { override fun run() { if (!AlarmeService.tocando) finish() else h.postDelayed(this, 700) } }

    private fun mandar(a: String) { startService(Intent(this, AlarmeService::class.java).setAction(a)); finish() }
    private val item get() = Dados.item(intent.getStringExtra("id"))

    /** O que a tela do alarme pode pedir. */
    inner class Pedidos {
        @JavascriptInterface fun pronta() = runOnUiThread { h.removeCallbacks(reserva); simples.visibility = View.GONE }
        @JavascriptInterface fun volume(alto: Boolean) = AlarmeService.volume(alto)
        @JavascriptInterface fun para(conferir: Boolean) = runOnUiThread { mandar(if (conferir) "conferir" else "parar") }
        @JavascriptInterface fun adia() = runOnUiThread { mandar("adiar") }
        @JavascriptInterface fun margens() = this@AlarmeActivity.margens.let { "{\"t\":${it.first},\"b\":${it.second}}" }
    }
    private val reserva = Runnable { Diario.anotar("alarme: tela simples"); simples.visibility = View.VISIBLE }

    private fun carregar() {
        simples.visibility = View.GONE; h.removeCallbacks(reserva); h.postDelayed(reserva, 6000)
        web.loadUrl("${Pagina.INICIO}alarme.html?id=${Uri.encode(intent.getStringExtra("id"))}&conf=${intent.getBooleanExtra("conf", false)}")
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onBackPressedDispatcher.addCallback(this) { }
        web = Pagina.nova(this).apply {
            addJavascriptInterface(Pedidos(), "CentralAlarme")
            webViewClient = object : Pagina.Cliente(this@AlarmeActivity, { recreate() }) { override fun semPagina() { h.removeCallbacks(reserva); reserva.run() } }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(r: PermissionRequest) = if (Pagina.soCamera(r) && Pagina.podeCamera(this@AlarmeActivity)) r.grant(r.resources) else r.deny()
                override fun onConsoleMessage(m: ConsoleMessage): Boolean { if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) Diario.anotar("alarme: erro na linha ${m.lineNumber()}"); return true }
            }
        }
        simples = ComposeView(this).apply { visibility = View.GONE; setContent { Simples() } }
        setContentView(FrameLayout(this).apply { addView(web, FrameLayout.LayoutParams(-1, -1)); addView(simples, FrameLayout.LayoutParams(-1, -1)) })
        Pagina.margens(web) { t, k -> margens = t to k; web.evaluateJavascript("window.centralMargens&&window.centralMargens($t,$k)", null) }
        carregar(); h.postDelayed(vigia, 1500)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        val outro = i.getStringExtra("id") != intent.getStringExtra("id") || i.getBooleanExtra("conf", false) != intent.getBooleanExtra("conf", false)
        setIntent(i); if (outro) carregar()
    }
    override fun onDestroy() { h.removeCallbacksAndMessages(null); web.destroy(); super.onDestroy() }

    @Composable
    private fun Simples() = Ceu {
        var hora by remember { mutableStateOf(LocalTime.now()) }
        LaunchedEffect(Unit) { while (true) { delay(1000); hora = LocalTime.now() } }
        Text(hora.truncatedTo(ChronoUnit.MINUTES).toString(), style = Titulo, fontSize = 104.sp, lineHeight = 108.sp, letterSpacing = (-4).sp)
        Text(item?.titulo ?: "Alarme", Modifier.padding(top = 18.dp), style = Titulo)
        if (!item?.texto.isNullOrBlank()) Text(item!!.texto, Modifier.padding(top = 10.dp))
        Spacer(Modifier.weight(1f))
        Botao("Adiar 10 min", Tinta.White, Tinta(0xFF0B1540)) { mandar("adiar") }
        Spacer(Modifier.height(12.dp))
        Botao("Parar", Tinta(0x33FFFFFF), Tinta.White) { mandar("parar") }
    }
}
