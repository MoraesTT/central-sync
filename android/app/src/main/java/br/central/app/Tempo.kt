package br.central.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/** Um tempo correndo, com começo e fim: bloco de estudo, descanso, hora de deitar. Uma barra anda no aviso e o celular chama no fim. */
data class Corrida(val tipo: String, val titulo: String, val ini: Long, val fim: Long, val id: String = "")

object Tempo {
    const val ESTUDO = "estudo"
    const val DESCANSO = "descanso"
    const val CAMA = "cama"
    private const val DESCANSO_MIN = 15
    /** O mesmo aviso do serviço do bloqueio: com dois avisos do app, o Android junta os dois num grupo e esconde a barra e os botões. */
    const val BARRA = 8
    private const val CHAMA = 13

    /** No Android 16 ou mais novo sobe para o alto da tela bloqueada e da barra do relógio, se o aparelho deixar; nos outros é a barra comum. */
    fun barra(c: Context, canal: String, titulo: String, texto: String, feito: Int, total: Int): Notification.Builder {
        val n = feito.coerceIn(0, total)
        val b = Notification.Builder(c, canal).setSmallIcon(R.drawable.ic_aviso).setContentTitle(titulo).setContentText(texto).setColor(VERDE)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC).setCategory(Notification.CATEGORY_PROGRESS)
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (Build.VERSION.SDK_INT >= 36) {
            b.setStyle(Notification.ProgressStyle().addProgressSegment(Notification.ProgressStyle.Segment(total).setColor(VERDE)).setProgress(n))
            b.extras.putBoolean("android.requestPromotedOngoing", true)
        } else b.setProgress(total, n, false)
        return b
    }

    fun botao(texto: String, pi: PendingIntent): Notification.Action = Notification.Action.Builder(null, texto, pi).build()

    fun comecar(c: Context, tipo: String, titulo: String, min: Int, id: String = "") {
        val agora = System.currentTimeMillis()
        val r = Corrida(tipo, titulo, agora, agora + min.coerceIn(1, 240) * 60_000L, id)
        Dados.correr(r); nm(c).cancel(CHAMA); chama = tipo != ESTUDO
        val am = c.getSystemService(AlarmManager::class.java)
        if (Agenda.podeExato(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.fim, Agenda.acao(c, "tempo-fim", "")) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.fim, Agenda.acao(c, "tempo-fim", ""))
        if (!FreioService.ajustar(c)) mostrar(c)
    }

    fun parar(c: Context) {
        c.getSystemService(AlarmManager::class.java).cancel(Agenda.acao(c, "tempo-fim", ""))
        Dados.correr(null); nm(c).cancel(BARRA); nm(c).cancel(CHAMA); FreioService.ajustar(c)
    }

    /** A próxima vez que a barra aparecer faz som: hora de deitar e descanso, que começam sozinhos. */
    private var chama = false
    fun mostrar(c: Context) { aviso(c)?.let { nm(c).notify(BARRA, it) } }

    /** Desenha a barra no ponto de agora. Quem repete isto a cada minuto é o FreioService, só com a tela acesa; a contagem do relógio é do sistema. */
    fun aviso(c: Context): Notification? {
        val r = Dados.corrida ?: return null; val agora = System.currentTimeMillis()
        if (agora >= r.fim) return null
        val min = ((r.fim - r.ini) / 60_000L).toInt().coerceAtLeast(1)
        val ate = horaCurta(Instant.ofEpochMilli(r.fim).atZone(ZoneId.systemDefault()).toLocalTime())
        val b = barra(c, if (r.tipo == ESTUDO) Agenda.TEMPO else Agenda.AVISOS, r.titulo, when (r.tipo) { CAMA -> "Deita até $ate."; DESCANSO -> "Bloco feito. Eu chamo às $ate."; else -> "Até $ate." }, ((agora - r.ini) / 60_000L).toInt(), min)
            .setOnlyAlertOnce(!chama).setWhen(r.fim).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true).setContentIntent(Agenda.abrirApp(c, if (r.tipo == CAMA) "saude" else "hoje"))
        when (r.tipo) {
            ESTUDO -> b.addAction(botao("Terminei", Agenda.acao(c, "tempo-fim", ""))).addAction(botao("Parar", Agenda.acao(c, "tempo-parar", "")))
            DESCANSO -> b.addAction(botao("Começar mais 1 hora", Agenda.acao(c, "tempo-estudo", ""))).addAction(botao("Chega por agora", Agenda.acao(c, "tempo-parar", "")))
            else -> b.addAction(botao("Já vou deitar", Agenda.acao(c, "tempo-parar", ""))).setDeleteIntent(Agenda.acao(c, "tempo-parar", ""))
        }
        chama = false
        return b.build()
    }

    /** O tempo acabou, ou a pessoa disse que terminou antes. */
    fun fim(c: Context) {
        val r = Dados.corrida ?: return
        parar(c)
        when (r.tipo) {
            ESTUDO -> { (r.id.ifEmpty { livre(r.ini) }).let { if (it.isNotEmpty()) Dados.terminou(it) }; comecar(c, DESCANSO, "Descanso de $DESCANSO_MIN min", DESCANSO_MIN) }
            DESCANSO -> chamar(c, "Acabou o descanso", "Mais 1 hora?", botao("Começar", Agenda.acao(c, "tempo-estudo", "")), botao("Chega por agora", Agenda.acao(c, "tempo-parar", "")))
            else -> chamar(c, "Hora de deitar", "Larga o celular.")
        }
    }

    /** "Mais 1 hora" não diz de que bloco é: vale para o bloco de hoje, ainda não feito, de hora mais perto. */
    private fun livre(ini: Long): String { val t = Instant.ofEpochMilli(ini).atZone(ZoneId.systemDefault()).toLocalDateTime()
        return Dados.config.itens.filter { it.cobra.estuda && it.valeEm(t.toLocalDate()) && !Dados.fez(it.chave) }.minByOrNull { Math.abs(it.hora.toSecondOfDay() - t.toLocalTime().toSecondOfDay()) }?.chave.orEmpty() }

    private fun chamar(c: Context, titulo: String, texto: String, vararg botoes: Notification.Action) = nm(c).notify(CHAMA, Notification.Builder(c, Agenda.AVISOS).setSmallIcon(R.drawable.ic_aviso).setColor(VERDE)
        .setContentTitle(titulo).setContentText(texto).setGroup("chama").setCategory(Notification.CATEGORY_REMINDER).setContentIntent(Agenda.abrirApp(c)).setAutoCancel(true).apply { botoes.forEach { addAction(it) } }.build())

    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)

    fun gravar(r: Corrida) = JSONObject().put("tipo", r.tipo).put("titulo", r.titulo).put("ini", r.ini).put("fim", r.fim).put("id", r.id)
    fun ler(o: JSONObject) = Corrida(o.getString("tipo"), o.getString("titulo"), o.getLong("ini"), o.getLong("fim"), o.optString("id"))
}

/** O verde da página, que aparece nos avisos. */
const val VERDE = 0xFF2F8F68.toInt()
