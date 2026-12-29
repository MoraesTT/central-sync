package br.central.app

import android.app.AppOpsManager
import android.app.Notification
import android.app.PendingIntent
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** Vê qual app está na tela (1x por segundo, só com a tela acesa), conta o tempo e cobre o app bloqueado. */
class FreioService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private var naTela = ""
    private var lidoAte = 0L
    private var ultimo = 0L
    private var acumulado = 0L
    private var cobriuEm = 0L
    private var falhas = 0
    private var releu = SystemClock.elapsedRealtime()

    override fun onBind(i: Intent?) = null

    private val tela = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { h.removeCallbacks(passo); if (i.action == Intent.ACTION_SCREEN_ON) { ultimo = SystemClock.elapsedRealtime(); voltou(); h.post(passo) } else { descarregar(); saiu() } }
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(tela, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) })
        lidoAte = System.currentTimeMillis() - 3_600_000L
        Diario.anotar("bloqueio: serviço começou")
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val n = fixo()
        if (Build.VERSION.SDK_INT >= 34) startForeground(Tempo.BARRA, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(Tempo.BARRA, n)
        ultimo = SystemClock.elapsedRealtime()
        h.removeCallbacks(passo)
        if (getSystemService(PowerManager::class.java).isInteractive) h.post(passo)
        return START_STICKY
    }

    /** Um aviso só para tudo: o tempo no app aberto, senão o tempo que corre, senão o bloqueio. */
    private fun fixo(): Notification = noApp ?: Tempo.aviso(this) ?: Notification.Builder(this, Agenda.FREIO).setSmallIcon(R.drawable.ic_aviso)
        .setContentTitle(if (Dados.config.freio.ligado) "Bloqueio ligado" else "Contando o tempo nos apps").setContentIntent(Agenda.abrirApp(this, "freio")).setOngoing(true).build()

    private val passo: Runnable = object : Runnable {
        override fun run() {
            try { if (Permissoes.uso(this@FreioService)) olhar(); andar(); ultimaVolta = System.currentTimeMillis() } catch (e: Exception) { Log.w("Central", "freio", e); if (falhas++ < 3) Diario.anotar("bloqueio: erro ${e.javaClass.simpleName}") }
            // O Claude pode ter posto uma cobrança na agenda com o app fechado.
            if (SystemClock.elapsedRealtime() - releu > 900_000L) { releu = SystemClock.elapsedRealtime(); Agenda.reagendar(this@FreioService) }
            h.postDelayed(this, 1000)
        }
    }

    private fun olhar() {
        val agoraMs = System.currentTimeMillis()
        // Relê 2 s para trás: o sistema entrega os eventos com pequeno atraso.
        val ev = getSystemService(UsageStatsManager::class.java).queryEvents(lidoAte - 2000, agoraMs)
        val e = UsageEvents.Event()
        var novo = naTela
        while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) novo = e.packageName else if (e.eventType == UsageEvents.Event.ACTIVITY_PAUSED && e.packageName == novo) novo = "" }
        lidoAte = agoraMs
        val t = SystemClock.elapsedRealtime()
        val passou = (t - ultimo).coerceIn(0, 3000); ultimo = t
        if (novo != naTela) { descarregar(); if (vigiado(naTela)) saiu(); naTela = novo; if (vigiado(novo)) { if (novo != sessaoDe) { sessaoDe = novo; sessao = 0; puxoes = 0 } else voltou() } }
        else if (vigiado(naTela)) { acumulado += passou; sessao += passou; if (acumulado >= 5000) descarregar() }
        if (!vigiado(naTela)) return
        Dados.vencer()
        val f = Dados.config.freio
        val uso = Dados.uso(naTela) + acumulado / 1000
        avisar(f, naTela, uso)
        val m = Regras.decidir(f, naTela, LocalDateTime.now(), uso)
        if (m == null) { puxar(f, uso); return }
        saiu()
        if (t - cobriuEm < 2500 || !Permissoes.sobrepor(this)) return
        cobriuEm = t
        Log.i("Central", "bloqueio $naTela $m")
        Diario.anotar("bloqueou $naTela $m")
        startActivity(Intent(this, BloqueioActivity::class.java).putExtra("pkg", naTela).putExtra("motivo", m.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    // Tempo seguido no mesmo app: sair por menos de dois minutos não zera.
    private var sessaoDe = ""
    private var sessao = 0L
    private var puxoes = 0
    private var saiuEm = 0L
    private var noApp: Notification? = null
    private var visto = -1 to -1
    private var chamouEm = 0L
    private fun saiu() { saiuEm = SystemClock.elapsedRealtime(); visto = -1 to -1; if (noApp != null) { noApp = null; nm().notify(Tempo.BARRA, fixo()) } }
    private fun voltou() { if (saiuEm > 0 && SystemClock.elapsedRealtime() - saiuEm > 120_000) { sessao = 0; puxoes = 0 } }
    private fun nm() = getSystemService(android.app.NotificationManager::class.java)

    /** Enquanto o app está na tela: uma barra com os minutos de hoje, que de tantos em tantos minutos seguidos desce na frente com uma frase. */
    private fun puxar(f: Freio, usoSeg: Long) {
        val app = f.apps.firstOrNull { it.pkg == naTela } ?: return
        if (f.puxao <= 0) return
        val hoje = (usoSeg / 60).toInt(); val seguidos = (sessao / 60_000L).toInt(); val vez = seguidos / f.puxao; val desce = vez > puxoes; val t = SystemClock.elapsedRealtime()
        // Trocar o aviso logo depois de descer recolheria a frase antes de dar para ler.
        if (!desce && (visto == hoje to seguidos || t - chamouEm < 10_000)) return
        visto = if (desce) -1 to -1 else hoje to seguidos // depois da frase, a barra volta aos minutos
        val teto = if (f.ligado && app.limite in 1..720) app.limite else maxOf(60, hoje)
        var titulo = "${app.nome}: $hoje min hoje"; var texto = if (teto == app.limite) "Faltam ${(teto - hoje).coerceAtLeast(0)} de $teto min." else "$seguidos min seguidos."
        if (desce) {
            puxoes = vez; chamouEm = t
            titulo = "$seguidos min seguidos no ${app.nome}"
            texto = (f.frases.getOrNull((vez - 1) % f.frases.size.coerceAtLeast(1)) ?: "Hora de sair.") + if (hoje > seguidos) " Hoje já são $hoje." else ""
            Log.i("Central", "puxão $naTela $seguidos min"); Diario.anotar("avisou $seguidos min seguidos em $naTela")
        }
        val sair = PendingIntent.getActivity(this, 5, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val b = Tempo.barra(this, if (desce) Agenda.DEMAIS else Agenda.TEMPO, titulo, texto, hoje, teto).setOnlyAlertOnce(!desce).setContentIntent(Agenda.abrirApp(this, "freio"))
            .addAction(Tempo.botao("Sair agora", sair)).addAction(Tempo.botao("Trancar 1 hora", Agenda.acao(this, "trancar", "")))
        if (Build.VERSION.SDK_INT >= 36) b.setShortCriticalText("$hoje min")
        noApp = b.build().also { nm().notify(Tempo.BARRA, it) }
    }

    /** A barra do estudo, do descanso e da hora de deitar anda uma vez por minuto. */
    private var andouEm = 0L
    private fun andar() { val m = System.currentTimeMillis() / 60_000L; if (m != andouEm) { andouEm = m; if (noApp == null) Tempo.mostrar(this) } }

    /** Uma vez por dia e por motivo, quando faltam cinco minutos para fechar. */
    private fun avisar(f: Freio, pkg: String, usoSeg: Long) {
        val agora = LocalDateTime.now(); val app = f.apps.firstOrNull { it.pkg == pkg && it.ativo } ?: return
        if (!f.ligado || Regras.decidir(f, pkg, agora, usoSeg) != null) return
        val resta = app.limite * 60L - usoSeg
        val (nome, titulo) = when {
            app.limite > 5 && resta <= 300 -> "av-lim:$pkg" to "Faltam ${((resta + 59) / 60).coerceAtLeast(1)} min de ${app.nome}"
            Regras.decidir(f, pkg, agora.plusMinutes(5), usoSeg) == Motivo.HORARIO -> "av-hora:$pkg" to "${app.nome} fecha em 5 min"
            else -> return
        }
        if (Dados.conta(nome) > 0) return
        Dados.contar(nome)
        val n = Notification.Builder(this, Agenda.AVISOS).setSmallIcon(R.drawable.ic_aviso).setContentTitle(titulo).setContentText("Depois ele fecha.").setContentIntent(Agenda.abrirApp(this, "freio")).setAutoCancel(true).setTimeoutAfter(60_000).build()
        getSystemService(android.app.NotificationManager::class.java).notify("freio", 7, n)
    }

    private fun vigiado(p: String) = Dados.config.freio.apps.any { it.pkg == p }
    private fun descarregar() { if (acumulado >= 1000 && vigiado(naTela)) Dados.somarUso(naTela, acumulado / 1000); acumulado = 0 }

    override fun onDestroy() { Diario.anotar("bloqueio: serviço parou"); ultimaVolta = 0; h.removeCallbacksAndMessages(null); descarregar(); unregisterReceiver(tela); super.onDestroy() }

    companion object {
        /** Última vez que olhou o app da tela; 0 = serviço parado. */
        @Volatile var ultimaVolta = 0L; private set

        /** Falso quando o serviço não ficou de pé. */
        fun ajustar(c: Context): Boolean {
            val i = Intent(c, FreioService::class.java)
            try {
                val f = Dados.config.freio
                if (Permissoes.uso(c) && (f.ligado || f.puxao > 0 || f.tranca > System.currentTimeMillis()) || Dados.corrida != null) { c.startForegroundService(i); return true }
                c.stopService(i)
            } catch (e: Exception) { Log.w("Central", "freio não iniciou", e); Diario.anotar("bloqueio: não começou, ${e.javaClass.simpleName}") }
            return false
        }
    }
}

/** Cobre o app bloqueado. Sair leva para a tela inicial; não há como abrir daqui. */
class BloqueioActivity : ComponentActivity() {
    private var pedido by mutableStateOf<Pair<String, Motivo>?>(null)

    private fun ler(i: Intent) { val m = Motivo.valueOf(i.getStringExtra("motivo") ?: "LIMITE"); pedido = (i.getStringExtra("pkg") ?: "") to m; Dados.barrou(m) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); ler(i) }

    private fun sair() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        ler(intent)
        setContent {
            val (pkg, motivo) = pedido ?: return@setContent
            val f = Dados.config.freio
            val app = f.apps.firstOrNull { it.pkg == pkg }
            val limite = app?.limite ?: 0
            val agora = remember(pedido) { LocalDateTime.now() }
            val abre = remember(pedido) { if (limite == 0) null else Regras.abreEm(f, pkg, agora, Dados.uso(pkg)) }
            BackHandler { sair() }
            Tela {
                Text(app?.nome ?: "App", fontWeight = FontWeight(600), color = Cinza)
                Text(
                    when { abre == null -> "Fechado"; abre.toLocalDate() == agora.toLocalDate() -> "Abre às ${horaCurta(abre.toLocalTime())}"; else -> "Abre amanhã às ${horaCurta(abre.toLocalTime())}" },
                    Modifier.padding(top = 8.dp, bottom = 12.dp), style = Titulo, fontSize = 46.sp, lineHeight = 52.sp, letterSpacing = (-1).sp,
                )
                Text(
                    when {
                        motivo == Motivo.TRANCADO -> "Você trancou."
                        motivo == Motivo.HORARIO -> f.janelas.firstOrNull { it.contem(agora) }?.let { "Você fechou das ${horaCurta(it.de)} às ${horaCurta(it.ate)}." } ?: "Fora do horário."
                        limite == 0 -> "Você escolheu zero minutos por dia."
                        else -> "Os $limite minutos de hoje acabaram."
                    },
                    color = Cinza,
                )
                Spacer(Modifier.weight(1f))
                Botao("Sair", Claro, Grafite) { sair() }
                Spacer(Modifier.height(12.dp))
                Botao("Abrir o Prumo", Grafite, Claro) { startActivity(Intent(this@BloqueioActivity, MainActivity::class.java).setAction("aba:freio").putExtra("aba", "freio").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
            }
        }
    }
}
