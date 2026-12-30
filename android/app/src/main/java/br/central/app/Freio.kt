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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
        override fun onReceive(c: Context, i: Intent) { h.removeCallbacks(passo); if (i.action == Intent.ACTION_SCREEN_ON) { ultimo = SystemClock.elapsedRealtime(); h.post(passo) } else { descarregar(); saiu() } }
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
        if (novo != naTela) { descarregar(); if (vigiado(naTela)) saiu(); naTela = novo }
        else if (vigiado(naTela)) { acumulado += passou; if (acumulado >= 5000) descarregar() }
        if (!vigiado(naTela)) return
        Dados.vencer()
        val f = Dados.config.freio
        val uso = Dados.uso(naTela) + acumulado / 1000
        avisar(f, naTela, uso)
        val m = Regras.decidir(f, naTela, LocalDateTime.now(), uso)
        val soma = Dados.soma() + acumulado / 1000
        if (m == null && !(Permissoes.sobrepor(this) && Regras.chega(f.puxao, soma, Dados.ultimoChega()))) { contar(f, uso, soma); return }
        saiu()
        if (t - cobriuEm < 2500 || !Permissoes.sobrepor(this)) return
        cobriuEm = t
        descarregar()
        Log.i("Central", "bloqueio $naTela ${m ?: "CHEGA"}")
        Diario.anotar(if (m != null) "bloqueou $naTela $m" else "tirou de $naTela, ${soma / 60} min somados")
        val i = if (m != null) Intent(this, BloqueioActivity::class.java).putExtra("pkg", naTela).putExtra("motivo", m.name) else Intent(this, ChegaActivity::class.java)
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }

    private var noApp: Notification? = null
    private var visto = ""
    private fun saiu() { visto = ""; if (noApp != null) { noApp = null; nm().notify(Tempo.BARRA, fixo()) } }
    private fun nm() = getSystemService(android.app.NotificationManager::class.java)

    /** Enquanto o app está na tela: uma barra com os minutos de hoje e quanto falta para sair. */
    private fun contar(f: Freio, usoSeg: Long, soma: Long) {
        val app = f.apps.firstOrNull { it.pkg == naTela } ?: return
        if (f.puxao <= 0) return
        val hoje = usoSeg / 60; val tudo = soma / 60
        val sai = ((f.puxao * 60L - soma + Dados.ultimoChega() + 59) / 60).coerceAtLeast(1)
        if (visto == "$hoje $tudo $sai") return
        visto = "$hoje $tudo $sai"
        val fecha = if (f.ligado && app.limite in 1..720) app.limite - hoje else Long.MAX_VALUE
        val home = PendingIntent.getActivity(this, 5, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val b = Tempo.barra(this, Agenda.TEMPO, if (tudo > hoje) "$tudo min hoje, $hoje no ${app.nome}" else "$hoje min hoje no ${app.nome}", if (fecha <= sai) "Fecha em $fecha min." else "Em $sai min você sai daqui.", (f.puxao - sai).toInt(), f.puxao)
            .setContentIntent(Agenda.abrirApp(this, "freio")).addAction(Tempo.botao("Sair agora", home)).addAction(Tempo.botao("Trancar 1 hora", Agenda.acao(this, "trancar", "")))
        if (Build.VERSION.SDK_INT >= 36) b.setShortCriticalText("$tudo min")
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

private fun ComponentActivity.sair() {
    startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    finish()
}
private fun ComponentActivity.abrirAba(aba: String) { startActivity(Intent(this, MainActivity::class.java).setAction("aba:$aba").putExtra("aba", aba).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }

/** Cobre o app bloqueado. Sair leva para a tela inicial; não há como abrir daqui. */
class BloqueioActivity : ComponentActivity() {
    private var pedido by mutableStateOf<Pair<String, Motivo>?>(null)

    private fun ler(i: Intent) { val m = Motivo.valueOf(i.getStringExtra("motivo") ?: "LIMITE"); pedido = (i.getStringExtra("pkg") ?: "") to m; Dados.barrou(m) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); ler(i) }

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
                Botao("Abrir o Prumo", Grafite, Claro) { abrirAba("freio") }
            }
        }
    }
}

/** Tira a pessoa do app a cada tantos minutos somados e diz o que fazer no lugar. Não tem botão de continuar: para voltar, só abrindo o app de novo. */
class ChegaActivity : ComponentActivity() {
    /** Qual parada de hoje é esta; muda quando a tela é reaproveitada. */
    private var vez by mutableIntStateOf(1)

    private fun ler(i: Intent) {
        if (!i.getBooleanExtra("prova", false) && Regras.chega(Dados.config.freio.puxao, Dados.soma(), Dados.ultimoChega())) Dados.chegou()
        vez = Dados.conta("chega").coerceAtLeast(1)
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); ler(i) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        ler(intent)
        setContent {
            val f = Dados.config.freio
            val (titulo, texto) = remember(vez) { (Regras.vez(f.frases, vez) ?: "Chega por agora").split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } } }
            val estudando = remember(vez) { Dados.corrida?.let { it.tipo == Tempo.ESTUDO && it.fim > System.currentTimeMillis() } == true }
            val rumo = remember(vez) { if (estudando) null else Regras.rumo(f, LocalDateTime.now()) }
            val faz = if (estudando) "O tempo de estudo ainda está correndo." else Regras.vez(rumo?.textos.orEmpty(), vez) ?: "Levanta e bebe uma água."
            val usos = remember(vez) { f.apps.map { it.nome to (Dados.uso(it.pkg) / 60).toInt() }.filter { it.second > 0 }.sortedByDescending { it.second } }
            BackHandler { sair() }
            Tela {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(titulo, style = Titulo, fontSize = 40.sp, lineHeight = 46.sp, letterSpacing = (-.5).sp)
                    Text("$texto $faz".trim(), Modifier.padding(top = 16.dp, bottom = 16.dp), fontSize = 20.sp, lineHeight = 28.sp)
                }
                Text("${Dados.soma() / 60} min hoje", style = Titulo)
                Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(12.dp), Arrangement.spacedBy(4.dp)) {
                    usos.forEachIndexed { n, u -> Box(Modifier.weight(u.second.toFloat()).fillMaxHeight().background(CORES[n % CORES.size], RoundedCornerShape(4.dp))) }
                }
                usos.forEachIndexed { n, u ->
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(CORES[n % CORES.size], RoundedCornerShape(2.dp))); Text(u.first, Modifier.padding(start = 12.dp).weight(1f), color = Cinza); Text("${u.second} min")
                    }
                }
                Text(if (vez > 1) "É a ${vez}ª vez hoje." else "É a primeira vez hoje.", Modifier.padding(top = 12.dp, bottom = 32.dp), color = Cinza)
                if (rumo != null && rumo.botao.isNotEmpty()) {
                    Botao(rumo.botao, Claro, Grafite) { if (rumo.aba == "estudo") { Tempo.comecar(this@ChegaActivity, Tempo.ESTUDO, "Estudo 1 hora", 60); sair() } else abrirAba(rumo.aba) }
                    Spacer(Modifier.height(12.dp)); Botao("Sair", Grafite, Claro) { sair() }
                } else Botao("Sair", Claro, Grafite) { sair() }
                TextButton({ Agenda.acao(this@ChegaActivity, "trancar", "").send(); sair() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Trancar por 1 hora", color = Cinza) }
            }
        }
    }
    private companion object { val CORES = listOf(Color(0xFF86C9A9), Claro, Cinza) }
}
