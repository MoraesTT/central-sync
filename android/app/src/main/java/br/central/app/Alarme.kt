package br.central.app

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.SystemClock
import android.os.Vibrator
import android.provider.Settings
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
    private var nivel = 1f
    // A subida: o som começa baixo e chega ao volume cheio em [sobe] segundos; a vibração entra na metade.
    private var sobe = 0
    private var subiu = 0L
    private var vibrou = false

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            "parar" -> { encerrar(); return START_NOT_STICKY }
            "adiar" -> { val texto = i.getStringExtra("texto").orEmpty(); val min = i.getIntExtra("min", 10); if (texto.isNotEmpty()) esperando(texto, min); adiar(1, min); return START_NOT_STICKY }
            "conferir" -> { Dados.item(id)?.let { Agenda.deNovo(this, it, 5, 0, conf = true) }; encerrar(); return START_NOT_STICKY }
        }
        val conf = i?.getBooleanExtra("conf", false) == true; vez = i?.getIntExtra("vez", 0) ?: 0
        val item = Dados.item(i?.getStringExtra("id"))
        id = item?.id ?: id
        val abre = Intent(this, AlarmeActivity::class.java).setAction("$id:$conf").putExtra("id", id).putExtra("conf", conf).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tela = PendingIntent.getActivity(this, 2, abre, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun botao(a: String) = PendingIntent.getService(this, 0, Intent(this, AlarmeService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, Agenda.ALARMES).setSmallIcon(R.drawable.ic_aviso)
            .setContentTitle(if (conf) "Levantou mesmo?" else item?.titulo ?: "Alarme").setContentText(if (conf) "Sem resposta, o alarme toca de novo." else item?.texto)
            .setCategory(Notification.CATEGORY_ALARM).setOngoing(true)
            .setContentIntent(tela).setFullScreenIntent(tela, true)
            // Sem isto o Android 12+ segura até 10 s o aviso de serviço sem botões (o alarme com missão), e a tela cheia vem junto com o aviso.
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .apply { if (!conf && item?.codigo != true) { addAction(Notification.Action.Builder(null, "Adiar 10 min", botao("adiar")).build()); addAction(Notification.Action.Builder(null, "Parar", botao("parar")).build()) } }.build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) else startForeground(9, n)
        if (item == null) { encerrar(); return START_NOT_STICKY }
        h.removeCallbacksAndMessages(null)
        Agenda.cancelarExtra(this, id); getSystemService(NotificationManager::class.java).cancel(ESPERA)
        tocando = true; atual = this; nivel = 1f; if (trava == null) sobe = item.sobe; desde = SystemClock.elapsedRealtime()
        // Com o celular em uso, a tela cheia do aviso vira só uma faixa no topo: quem pode aparecer sobre os outros apps abre direto.
        if (Settings.canDrawOverlays(this)) try { startActivity(abre) } catch (e: Exception) { Diario.anotar("alarme: não abriu direto, ${e.javaClass.simpleName}") }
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
        if (trava != null) { h.post(degrau); return }
        trava = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "central:alarme").apply { acquire(11 * 60_000L) }
        val attr = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ligarSom(attr, Dados.item(id)?.som.orEmpty())
    }

    private fun vibrar() { vibrou = true; getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 500), 0), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()) }

    /** O toque escolhido pode falhar (arquivo estragado, por exemplo): aí vai o toque do app, depois um bipe, e tenta de novo. */
    private fun ligarSom(attr: AudioAttributes, escolhido: String) {
        val doApp = Uri.parse("android.resource://$packageName/${R.raw.toque}")
        for ((nome, uri) in listOf("escolhido" to Sons.arquivo(this, escolhido)?.let(Uri::fromFile), "app" to doApp)) {
            if (uri == null) continue
            val m = MediaPlayer()
            try {
                m.setAudioAttributes(attr); m.setDataSource(this, uri); m.isLooping = true; m.prepare(); som = m; subiu = SystemClock.elapsedRealtime(); aplicar(); m.start(); h.post(degrau)
                bipe?.release(); bipe = null
                Log.i("Central", "alarme tocando som=true ($nome)")
                Diario.anotar("alarme com som ($nome)")
                return
            } catch (e: Exception) { Log.w("Central", "toque $nome falhou: $e"); Diario.anotar("toque $nome falhou, ${e.javaClass.simpleName}"); m.release(); som = null }
        }
        if (!vibrou) vibrar()
        try { if (bipe == null) bipe = ToneGenerator(AudioManager.STREAM_ALARM, 100).apply { startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK) } } catch (e: Exception) { Log.w("Central", "bipe falhou: $e") }
        h.postDelayed({ ligarSom(attr, escolhido) }, 3000)
    }

    /** Mais baixo durante a missão; zero enquanto a pessoa escolhe se espera. O silêncio nunca dura: volta sozinho se a página não disser nada. */
    private fun volume(v: Float) {
        if (v == 0f) getSystemService(Vibrator::class.java)?.cancel() else if (nivel == 0f) { sobe = 0; vibrar() } // depois do silêncio ele volta inteiro
        nivel = v; h.removeCallbacks(volta); if (v == 0f) h.postDelayed(volta, 45_000L)
        aplicar()
    }
    private fun aplicar() { val v = nivel * Regras.ganho(SystemClock.elapsedRealtime() - subiu, sobe); try { som?.setVolume(v, v) } catch (_: IllegalStateException) { } }
    private val degrau = object : Runnable { override fun run() {
        val t = SystemClock.elapsedRealtime() - subiu; aplicar()
        if (!vibrou && nivel > 0f && t >= sobe * 500L) vibrar()
        if (t < sobe * 1000L) h.postDelayed(this, 500) else Log.i("Central", "alarme no volume cheio depois de $t ms")
    } }
    private val volta = Runnable { volume(1f) }

    private fun adiar(n: Int, min: Int = 10) { Dados.item(id)?.let { Agenda.deNovo(this, it, min.toLong(), n) }; encerrar() }

    /** Entre uma missão e outra: diz o que falta. Tocar no aviso faz agora. */
    private fun esperando(texto: String, min: Int) {
        val ja = PendingIntent.getForegroundService(this, 3, Intent(this, AlarmeService::class.java).setAction("ja:$id").putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        getSystemService(NotificationManager::class.java).notify(ESPERA, Notification.Builder(this, Agenda.ALARMES).setSmallIcon(R.drawable.ic_aviso)
            .setContentTitle(texto).setContentText("Toque para fazer agora.").setWhen(System.currentTimeMillis() + min * 60_000L).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true).setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setContentIntent(ja).build())
    }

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
        private const val ESPERA = 10
        private var desde = 0L
        fun volume(v: Float) { atual?.run { h.post { volume(v) } } }
        /** Há quanto tempo o som começou: vai para o relatório quando a tela aparece. */
        fun atraso() = SystemClock.elapsedRealtime() - desde
    }
}

/** A tela do alarme é a da página. Se ela não abrir em poucos segundos, aparece a tela simples: ninguém fica preso com o som tocando. */
class AlarmeActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var simples: ComposeView
    private val h = Handler(Looper.getMainLooper())
    private var margens = 0 to 0
    private val vigia = object : Runnable { override fun run() { if (!AlarmeService.tocando) finish() else h.postDelayed(this, 700) } }

    private var botoes by mutableStateOf(false)
    private fun mandar(a: String, min: Int = 10, texto: String = "") { startService(Intent(this, AlarmeService::class.java).setAction(a).putExtra("min", min).putExtra("texto", texto)); finish() }
    private val item get() = Dados.item(intent.getStringExtra("id"))

    /** O que a tela do alarme pode pedir. */
    inner class Pedidos {
        @JavascriptInterface fun pronta() = runOnUiThread { h.removeCallbacks(reserva); simples.visibility = View.GONE; Diario.anotar("alarme: missão pronta em ${AlarmeService.atraso()} ms") }
        @JavascriptInterface fun volume(alto: Boolean) = AlarmeService.volume(if (alto) 1f else .2f)
        @JavascriptInterface fun cala() = AlarmeService.volume(0f)
        @JavascriptInterface fun para(conferir: Boolean) = runOnUiThread { mandar(if (conferir) "conferir" else "parar") }
        @JavascriptInterface fun adia(min: Int, texto: String) = runOnUiThread { mandar("adiar", min.coerceIn(1, 60), texto) }
        @JavascriptInterface fun margens() = this@AlarmeActivity.margens.let { "{\"t\":${it.first},\"b\":${it.second}}" }
    }
    private val reserva = Runnable { Diario.anotar("alarme: tela simples"); botoes = true; simples.visibility = View.VISIBLE }

    private fun carregar() {
        // Hora e nome aparecem na hora, desenhados pelo celular; a página entra por cima quando estiver pronta.
        botoes = false; simples.visibility = View.VISIBLE; h.removeCallbacks(reserva); h.postDelayed(reserva, 6000)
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
        simples = ComposeView(this).apply { setContent { Simples() } }
        setContentView(FrameLayout(this).apply { addView(web, FrameLayout.LayoutParams(-1, -1)); addView(simples, FrameLayout.LayoutParams(-1, -1)) })
        Pagina.margens(web) { t, k -> margens = t to k; web.evaluateJavascript("window.centralMargens&&window.centralMargens($t,$k)", null) }
        carregar(); h.postDelayed(vigia, 1500)
        Log.i("Central", "tela do alarme em ${AlarmeService.atraso()} ms"); Diario.anotar("alarme: tela em ${AlarmeService.atraso()} ms")
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        val outro = i.getStringExtra("id") != intent.getStringExtra("id") || i.getBooleanExtra("conf", false) != intent.getBooleanExtra("conf", false)
        setIntent(i); if (outro) carregar()
    }
    override fun onDestroy() { h.removeCallbacksAndMessages(null); web.destroy(); super.onDestroy() }

    @Composable
    private fun Simples() = Tela {
        var hora by remember { mutableStateOf(LocalTime.now()) }
        LaunchedEffect(Unit) { while (true) { delay(1000); hora = LocalTime.now() } }
        Text(hora.truncatedTo(ChronoUnit.MINUTES).toString(), style = Titulo, fontSize = 88.sp, lineHeight = 92.sp, letterSpacing = (-3).sp)
        Text(if (intent.getBooleanExtra("conf", false)) "Levantou mesmo?" else item?.titulo ?: "Alarme", Modifier.padding(top = 18.dp), style = Titulo)
        if (!item?.texto.isNullOrBlank()) Text(item!!.texto, Modifier.padding(top = 10.dp))
        Spacer(Modifier.weight(1f))
        if (botoes) {
            Botao("Adiar 10 min", Claro, Grafite) { mandar("adiar") }
            Spacer(Modifier.height(12.dp))
            Botao("Parar", Grafite, Claro) { mandar("parar") }
        }
    }
}
