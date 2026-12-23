package br.central.app

import android.app.AppOpsManager
import android.app.Notification
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDateTime

object Permissoes {
    fun uso(c: Context): Boolean {
        val ops = c.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    }
    fun sobrepor(c: Context) = Settings.canDrawOverlays(c)
    fun freio(c: Context) = uso(c) && sobrepor(c)
}

/** Vê qual app está na tela (1x por segundo, só com a tela acesa), conta o tempo e abre a pausa. */
class FreioService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private var naTela = ""
    private var lidoAte = 0L
    private var ultimo = 0L
    private var acumulado = 0L
    private var pausaEm = 0L

    override fun onBind(i: Intent?) = null

    private val tela = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { h.removeCallbacks(passo); if (i.action == Intent.ACTION_SCREEN_ON) { ultimo = SystemClock.elapsedRealtime(); h.post(passo) } else descarregar() }
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(tela, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) })
        lidoAte = System.currentTimeMillis() - 3_600_000L
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val n = Notification.Builder(this, Agenda.FREIO).setSmallIcon(R.drawable.ic_aviso).setContentTitle("Freio ligado").setContentIntent(Agenda.abrirApp(this)).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(8, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(8, n)
        ultimo = SystemClock.elapsedRealtime()
        h.removeCallbacks(passo)
        if (getSystemService(PowerManager::class.java).isInteractive) h.post(passo)
        return START_STICKY
    }

    private val passo: Runnable = object : Runnable {
        override fun run() {
            try { olhar() } catch (e: Exception) { Log.w("Central", "freio", e) }
            h.postDelayed(this, 1000)
        }
    }

    private fun olhar() {
        val agoraMs = System.currentTimeMillis()
        // Relê 2 s para trás: o sistema entrega os eventos com pequeno atraso.
        val ev = getSystemService(UsageStatsManager::class.java).queryEvents(lidoAte - 2000, agoraMs)
        val e = UsageEvents.Event()
        var novo = naTela
        while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) novo = e.packageName }
        lidoAte = agoraMs
        val t = SystemClock.elapsedRealtime()
        val passou = (t - ultimo).coerceIn(0, 3000); ultimo = t
        if (novo != naTela) { descarregar(); naTela = novo } else if (vigiado(naTela)) { acumulado += passou; if (acumulado >= 5000) descarregar() }
        if (!vigiado(naTela)) return
        val f = Dados.config.freio
        val m = Regras.decidir(f, naTela, LocalDateTime.now(), Dados.uso(naTela) + acumulado / 1000, Dados.liberadoAte(naTela), Estudos.estudando(), Estudos.minutosHoje()) ?: return
        if (t - pausaEm < 2500 || !Permissoes.sobrepor(this)) return
        pausaEm = t
        Log.i("Central", "pausa $naTela $m")
        Dados.contar("pausa")
        startActivity(Intent(this, PausaActivity::class.java).putExtra("pkg", naTela).putExtra("motivo", m.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    private fun vigiado(p: String) = Dados.config.freio.apps.any { it.pkg == p }
    private fun descarregar() { if (acumulado >= 1000 && vigiado(naTela)) Dados.somarUso(naTela, acumulado / 1000); acumulado = 0 }

    override fun onDestroy() { h.removeCallbacksAndMessages(null); descarregar(); unregisterReceiver(tela); super.onDestroy() }

    companion object {
        fun ajustar(c: Context) {
            val i = Intent(c, FreioService::class.java)
            try {
                if (Dados.config.freio.ligado && Permissoes.uso(c)) c.startForegroundService(i) else c.stopService(i)
            } catch (e: Exception) { Log.w("Central", "freio não iniciou", e) }
        }
    }
}

class PausaActivity : ComponentActivity() {
    private var pedido by mutableStateOf<Pair<String, Motivo>?>(null)
    private var resolvido = false

    private fun ler(i: Intent) { resolvido = false; pedido = (i.getStringExtra("pkg") ?: "") to Motivo.valueOf(i.getStringExtra("motivo") ?: "ENTRADA") }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); ler(i) }

    private fun desistir() {
        if (!resolvido) { resolvido = true; Dados.contar("desistiu") }
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun estudar() {
        if (!resolvido) { resolvido = true; Dados.contar("desistiu") }
        startActivity(Intent(this, MainActivity::class.java).setAction("aba:estudo").putExtra("aba", "estudo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun abrir(pkg: String) {
        resolvido = true
        Dados.liberar(pkg, Dados.config.freio.sessao); Dados.contar("abriu")
        packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
        finish()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        ler(intent)
        setContent {
            val (pkg, motivo) = pedido ?: return@setContent
            val f = Dados.config.freio
            val app = f.apps.firstOrNull { it.pkg == pkg }
            val nome = app?.nome ?: pkg
            var falta by remember(pedido) { mutableIntStateOf(f.espera) }
            // A contagem só anda com esta tela aberta.
            LaunchedEffect(pedido) { while (falta > 0) { delay(1000); if (hasWindowFocus()) falta-- } }
            val frase = remember(pedido) { Dados.config.frases.randomOrNull() ?: "O que você ia fazer antes de pegar o celular?" }
            val fim = remember(pedido) { Regras.fimDaJanela(f, LocalDateTime.now()) }
            Tema {
                BackHandler { desistir() }
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        when (motivo) {
                            Motivo.ENTRADA -> "$nome, de novo?"
                            Motivo.LIMITE -> "Acabou o $nome de hoje"
                            Motivo.HORARIO -> "$nome trancado"
                            Motivo.ESTUDANDO -> "Você está estudando"
                            Motivo.ANTES -> "Primeiro o estudo"
                        }, fontSize = 34.sp, lineHeight = 40.sp, fontFamily = Fell, color = Osso, textAlign = TextAlign.Center,
                    )
                    Text(
                        when (motivo) {
                            Motivo.ENTRADA -> frase
                            Motivo.LIMITE -> "Foram ${minutos(Dados.uso(pkg))} minutos. Abre de novo amanhã."
                            Motivo.HORARIO -> "Abre às ${fim?.toLocalTime() ?: ""}. $frase"
                            Motivo.ESTUDANDO -> Estudos.bloco?.let { "${it.materia}: faltam ${((it.fim - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)} min. O $nome espera." } ?: frase
                            Motivo.ANTES -> "Você estudou ${Estudos.minutosHoje()} min hoje. O $nome abre com ${f.antesMin}."
                        }, Modifier.padding(top = 18.dp), fontSize = 18.sp, lineHeight = 26.sp, color = Cinza, textAlign = TextAlign.Center,
                    )
                    if (motivo == Motivo.ENTRADA) Text("Hoje: ${minutos(Dados.uso(pkg))} de ${app?.limite ?: 0} min", Modifier.padding(top = 26.dp), color = Osso)
                    Spacer(Modifier.weight(1f))
                    if (motivo == Motivo.ANTES) { Botao("Estudar agora", Modifier.fillMaxWidth()) { estudar() }; Spacer(Modifier.height(12.dp)) }
                    Botao("Sair", Modifier.fillMaxWidth(), cheio = motivo != Motivo.ANTES) { desistir() }
                    if (motivo == Motivo.ENTRADA) {
                        Spacer(Modifier.height(12.dp))
                        if (falta > 0) Text("Dá para abrir em $falta s", Modifier.padding(vertical = 14.dp), color = Cinza)
                        else Botao("Abrir por ${f.sessao} min", Modifier.fillMaxWidth(), cheio = false) { abrir(pkg) }
                    }
                }
            }
        }
    }
}

fun minutos(seg: Long) = if (seg in 1..59) "menos de 1" else "${seg / 60}"
