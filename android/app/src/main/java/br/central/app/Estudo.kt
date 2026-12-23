package br.central.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

data class Materia(val nome: String, val questoes: Int)
data class Prova(val nome: String, val quando: String, val data: LocalDate?, val alvo: Int, val nota: String, val materias: List<Materia>)
data class Estudo(val metaMin: Int = 120, val atual: Int = 0, val provas: List<Prova> = emptyList()) { val prova get() = provas.getOrNull(atual) ?: provas.firstOrNull() }

data class Sessao(val dia: LocalDate, val materia: String, val min: Int, val feitas: Int, val certas: Int)

/** Um erro anotado, que volta em 1, 7 e 30 dias. Errou de novo: recomeça. */
data class Revisao(val id: String, val materia: String, val texto: String, val etapa: Int, val para: LocalDate)

data class Sugestao(val materia: Materia, val porque: String)

object Contas {
    val INTERVALOS = listOf(1L, 7L, 30L)
    const val MINIMO = 20

    fun minutos(s: List<Sessao>, d: LocalDate) = s.filter { it.dia == d }.sumOf { it.min }

    /** Acerto nas últimas 100 questões da matéria, e quantas entraram na conta. */
    fun acerto(s: List<Sessao>, materia: String): Pair<Double, Int> {
        var feitas = 0; var certas = 0
        for (x in s.asReversed()) if (x.materia == materia && x.feitas > 0 && feitas < 100) { feitas += x.feitas; certas += x.certas }
        return (if (feitas == 0) 0.0 else certas.toDouble() / feitas) to feitas
    }

    /**
     * O que rende mais ponto agora: questões que a matéria vale na prova × o que ainda erra × há quanto tempo não vê.
     * Com pouca questão feita, o acerto é puxado para 50%.
     */
    fun sugerir(p: Prova, s: List<Sessao>, hoje: LocalDate): Sugestao? = p.materias.maxByOrNull { m ->
        val (a, n) = acerto(s, m.nome)
        val suave = (a * n + 5) / (n + 10)
        val dias = s.lastOrNull { it.materia == m.nome }?.let { ChronoUnit.DAYS.between(it.dia, hoje).coerceIn(0, 14) } ?: 14
        m.questoes * (1 - suave) * (0.4 + dias / 7.0)
    }?.let { m ->
        val (a, n) = acerto(s, m.nome)
        val ult = s.lastOrNull { it.materia == m.nome }?.let { ChronoUnit.DAYS.between(it.dia, hoje) }
        val visto = when (ult) { null -> "você ainda não estudou aqui"; 0L -> "você viu hoje"; 1L -> "você viu ontem"; else -> "faz $ult dias que não vê" }
        Sugestao(m, "Vale ${m.questoes} questões na prova" + (if (n >= MINIMO) ", você acerta ${Math.round(a * 100)}%" else "") + " e $visto.")
    }

    /** Pontos que faria hoje. null enquanto houver matéria com menos de [MINIMO] questões feitas. */
    fun nota(p: Prova, s: List<Sessao>): Double? {
        val r = p.materias.map { it.questoes to acerto(s, it.nome) }
        return if (r.isEmpty() || r.any { it.second.second < MINIMO }) null else r.sumOf { it.first * it.second.first }
    }

    fun sequencia(s: List<Sessao>, hoje: LocalDate, minimo: Int): Int {
        fun ok(d: LocalDate) = minutos(s, d) >= minimo
        var n = if (ok(hoje)) 1 else 0; var d = hoje.minusDays(1)
        while (n < 1000 && ok(d)) { n++; d = d.minusDays(1) }
        return n
    }

    /** Próxima etapa, ou null quando já passou pelas três. */
    fun revisar(r: Revisao, lembrou: Boolean, hoje: LocalDate): Revisao? {
        val e = if (lembrou) r.etapa + 1 else 0
        return if (e >= INTERVALOS.size) null else r.copy(etapa = e, para = hoje.plusDays(INTERVALOS[e]))
    }
}

/** Bloco em andamento. O tempo é o planejado: esquecer o celular ligado não vira estudo. */
data class Bloco(val materia: String, val inicio: Long, val min: Int) {
    val fim get() = inicio + min * 60_000L
    fun acabou(agora: Long = System.currentTimeMillis()) = agora >= fim
}

object Estudos {
    private lateinit var app: Context
    private val p get() = app.getSharedPreferences("estudo", Context.MODE_PRIVATE)

    var sessoes by mutableStateOf<List<Sessao>>(emptyList()); private set
    var revisoes by mutableStateOf<List<Revisao>>(emptyList()); private set
    var bloco by mutableStateOf<Bloco?>(null); private set

    fun iniciar(c: Context) {
        app = c.applicationContext
        val s = JSONArray(p.getString("sessoes", "[]"))
        sessoes = (0 until s.length()).map { s.getJSONObject(it) }.map { Sessao(LocalDate.parse(it.getString("d")), it.getString("m"), it.getInt("min"), it.getInt("f"), it.getInt("c")) }
        val r = JSONArray(p.getString("revisoes", "[]"))
        revisoes = (0 until r.length()).map { r.getJSONObject(it) }.map { Revisao(it.getString("id"), it.getString("m"), it.getString("t"), it.getInt("e"), LocalDate.parse(it.getString("p"))) }
        bloco = p.getString("bloco", null)?.let { JSONObject(it) }?.let { Bloco(it.getString("m"), it.getLong("i"), it.getInt("min")) }
        bloco?.let { if (!it.acabou()) avisarFim(it) }
    }

    private fun gravar() = p.edit()
        .putString("sessoes", JSONArray(sessoes.map { JSONObject().put("d", "${it.dia}").put("m", it.materia).put("min", it.min).put("f", it.feitas).put("c", it.certas) }).toString())
        .putString("revisoes", JSONArray(revisoes.map { JSONObject().put("id", it.id).put("m", it.materia).put("t", it.texto).put("e", it.etapa).put("p", "${it.para}") }).toString())
        .putString("bloco", bloco?.let { JSONObject().put("m", it.materia).put("i", it.inicio).put("min", it.min).toString() })
        .apply()

    fun estudando() = bloco?.acabou() == false

    /** Conta também o bloco que terminou e ainda não foi registrado. */
    fun minutosHoje(): Int = Contas.minutos(sessoes, LocalDate.now()) + (bloco?.takeIf { it.acabou() }?.min ?: 0)

    private fun pi() = PendingIntent.getBroadcast(app, 0, Intent(app, FimDoBlocoReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun avisarFim(b: Bloco) {
        val am = app.getSystemService(AlarmManager::class.java)
        if (Agenda.podeExato(app)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, b.fim, pi()) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, b.fim, pi())
        app.getSystemService(NotificationManager::class.java).notify("bloco", 1, Notification.Builder(app, Agenda.FREIO).setSmallIcon(R.drawable.ic_aviso)
            .setContentTitle(b.materia).setContentText("Bloco de ${b.min} min. Instagram trancado até o fim.").setUsesChronometer(true).setChronometerCountDown(true).setWhen(b.fim).setShowWhen(true)
            .setOngoing(true).setContentIntent(Agenda.abrirApp(app)).build())
    }

    private fun limpar() {
        app.getSystemService(AlarmManager::class.java).cancel(pi())
        app.getSystemService(NotificationManager::class.java).run { cancel("bloco", 1); cancel("fim-bloco", 1) }
    }

    fun comecar(materia: String, min: Int) { bloco = Bloco(materia, System.currentTimeMillis(), min); gravar(); avisarFim(bloco!!); FreioService.ajustar(app) }

    /** Parou no meio: valem os minutos que passaram. */
    fun parar() { val b = bloco ?: return; bloco = b.copy(min = ((System.currentTimeMillis() - b.inicio) / 60_000).toInt().coerceIn(0, b.min)); if (bloco!!.min == 0) bloco = null; gravar(); limpar() }

    fun registrar(feitas: Int, certas: Int, erros: String) {
        val b = bloco ?: return
        val dia = java.time.Instant.ofEpochMilli(b.inicio).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        sessoes = sessoes + Sessao(dia, b.materia, b.min, feitas, certas.coerceAtMost(feitas))
        revisoes = revisoes + erros.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { Revisao(UUID.randomUUID().toString(), b.materia, it, 0, LocalDate.now().plusDays(1)) }
        bloco = null; gravar(); limpar(); marcarMetas()
    }

    fun revisar(r: Revisao, lembrou: Boolean) { val n = Contas.revisar(r, lembrou, LocalDate.now()); revisoes = revisoes.mapNotNull { if (it.id == r.id) n else it }; gravar() }

    fun marcarMetas() {
        val hoje = LocalDate.now(); val m = minutosHoje()
        Dados.config.itens.filter { it.meta && it.estudoMin in 1..m && Dados.feitoEm(it.id, hoje) == null }.forEach { Dados.marcar(it.id, true); Agenda.cancelarExtra(app, it.id); app.getSystemService(NotificationManager::class.java).cancel(it.id, 1) }
    }
}

class FimDoBlocoReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val b = Estudos.bloco ?: return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.cancel("bloco", 1)
        Estudos.marcarMetas()
        nm.notify("fim-bloco", 1, Notification.Builder(c, Agenda.AVISOS).setSmallIcon(R.drawable.ic_aviso).setContentTitle("Bloco de ${b.min} min feito")
            .setContentText("${b.materia}. Anote quantas fez e quantas acertou.").setContentIntent(Agenda.abrirApp(c, "estudo")).setAutoCancel(true).build())
    }
}
