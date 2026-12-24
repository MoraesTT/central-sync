package br.central.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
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
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Toca em volume de alarme até a pessoa parar ou adiar (no máximo 10 min; depois adia sozinho). */
class AlarmeService : Service() {
    private var som: MediaPlayer? = null
    private var bipe: ToneGenerator? = null
    private var trava: PowerManager.WakeLock? = null
    private val h = Handler(Looper.getMainLooper())
    private var id = ""

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            "parar" -> { encerrar(); return START_NOT_STICKY }
            "adiar" -> { adiar(); return START_NOT_STICKY }
        }
        val item = Dados.item(i?.getStringExtra("id"))
        id = item?.id ?: id
        val tela = PendingIntent.getActivity(this, 2, Intent(this, AlarmeActivity::class.java).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun botao(a: String) = PendingIntent.getService(this, 0, Intent(this, AlarmeService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, Agenda.ALARMES).setSmallIcon(R.drawable.ic_aviso)
            .setContentTitle(item?.titulo ?: "Alarme").setContentText(item?.texto)
            .setCategory(Notification.CATEGORY_ALARM).setOngoing(true)
            .setContentIntent(tela).setFullScreenIntent(tela, true)
            .addAction(Notification.Action.Builder(null, "Adiar 10 min", botao("adiar")).build())
            .addAction(Notification.Action.Builder(null, "Parar", botao("parar")).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) else startForeground(9, n)
        if (item == null) { encerrar(); return START_NOT_STICKY }
        h.removeCallbacksAndMessages(null)
        tocar()
        tocando = true
        h.postDelayed({ adiar() }, 10 * 60_000L)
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
                m.setAudioAttributes(attr); m.setDataSource(this, uri); m.isLooping = true; m.prepare(); m.start(); som = m
                bipe?.release(); bipe = null
                Log.i("Central", "alarme tocando som=true ($nome)")
                Diario.anotar("alarme com som ($nome)")
                return
            } catch (e: Exception) { Log.w("Central", "toque $nome falhou: $e"); Diario.anotar("toque $nome falhou, ${e.javaClass.simpleName}"); m.release() }
        }
        try { if (bipe == null) bipe = ToneGenerator(AudioManager.STREAM_ALARM, 100).apply { startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK) } } catch (e: Exception) { Log.w("Central", "bipe falhou: $e") }
        h.postDelayed({ ligarSom(attr) }, 3000)
    }

    private fun adiar() { Dados.item(id)?.let { Agenda.deNovo(this, it, 10, 1) }; encerrar() }

    private fun encerrar() {
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() {
        tocando = false
        h.removeCallbacksAndMessages(null)
        som?.run { stop(); release() }; som = null
        bipe?.release(); bipe = null
        getSystemService(Vibrator::class.java)?.cancel()
        trava?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object { var tocando by mutableStateOf(false) }
}

class AlarmeActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        val item = Dados.item(intent.getStringExtra("id"))
        fun mandar(a: String) { startService(Intent(this, AlarmeService::class.java).setAction(a)); finish() }
        setContent {
            Tela(CorAlarme) {
                BackHandler { }
                var hora by remember { mutableStateOf(LocalTime.now()) }
                LaunchedEffect(Unit) { while (true) { delay(1000); hora = LocalTime.now(); if (!AlarmeService.tocando) finish() } }
                Text(hora.truncatedTo(ChronoUnit.MINUTES).toString(), style = Titulo, fontSize = 104.sp, lineHeight = 108.sp, letterSpacing = (-5).sp)
                Text(item?.titulo ?: "Alarme", Modifier.padding(top = 18.dp), style = Titulo, fontSize = 34.sp, lineHeight = 37.sp)
                if (!item?.texto.isNullOrBlank()) Text(item!!.texto, Modifier.padding(top = 12.dp))
                Spacer(Modifier.weight(1f))
                Botao("Parar") { if (item?.meta == true) Dados.marcar(item.id, true); mandar("parar") }
                Spacer(Modifier.height(10.dp))
                Botao("Adiar 10 min", cheio = false) { mandar("adiar") }
            }
        }
    }
}
