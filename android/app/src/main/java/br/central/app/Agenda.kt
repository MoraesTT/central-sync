package br.central.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

object Agenda {
    const val AVISOS = "avisos"
    const val ALARMES = "alarmes"
    const val FREIO = "freio"
    const val TEMPO = "tempo"
    const val DEMAIS = "demais"
    const val COBRA = "cobra"
    private const val ITEM = "item"
    /** Item com data só é marcado a menos deste tanto: a lista traz a semana inteira, e o Android limita os alarmes de cada app. */
    private const val HORAS = 36L

    fun canais(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(AVISOS, "Avisos e metas", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        nm.createNotificationChannel(NotificationChannel(COBRA, "Cobranças", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true); vibrationPattern = longArrayOf(0, 250, 150, 250) })
        // O som do alarme sai do AlarmeService, em volume de alarme; o canal fica mudo para não tocar duas vezes.
        nm.createNotificationChannel(NotificationChannel(ALARMES, "Alarmes", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) })
        nm.createNotificationChannel(NotificationChannel(FREIO, "Bloqueio ligado", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(TEMPO, "Tempo correndo", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null); enableVibration(false); setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(DEMAIS, "Tempo demais no app", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true); setShowBadge(false) })
    }

    private fun intencao(c: Context, id: String, vez: Int, extra: Boolean, conf: Boolean = false) =
        Intent(c, DisparoReceiver::class.java).setAction((if (extra) "extra:" else "item:") + id).putExtra("id", id).putExtra("vez", vez).putExtra("conf", conf)

    private fun pi(c: Context, i: Intent) = PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun podeExato(c: Context) = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun marcar(c: Context, quando: LocalDateTime, alarme: Boolean, pi: PendingIntent) {
        val am = c.getSystemService(AlarmManager::class.java)
        val ms = quando.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        when {
            !podeExato(c) -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
            alarme -> am.setAlarmClock(AlarmManager.AlarmClockInfo(ms, abrirApp(c)), pi)
            else -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
        }
    }

    fun abrirApp(c: Context, aba: String = "hoje"): PendingIntent =
        PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java).setAction("aba:$aba").putExtra("aba", aba), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Marca a próxima vez de cada item e cancela o que foi desligado ou apagado. */
    fun reagendar(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val p = c.getSharedPreferences("agenda", Context.MODE_PRIVATE)
        val itens = Dados.itens()
        val vivos = itens.filter { it.ativo }.map { it.id }.toSet()
        for (id in p.getStringSet("ids", emptySet())!! - vivos) {
            am.cancel(pi(c, intencao(c, id, 0, false))); am.cancel(pi(c, intencao(c, id, 0, true)))
        }
        val agora = LocalDateTime.now()
        for (i in itens) Regras.proxima(i, agora)?.takeIf { i.uma == null || i.alarme || it < agora.plusHours(HORAS) }?.let { marcar(c, it, i.alarme, pi(c, intencao(c, i.id, 0, false))) } ?: am.cancel(pi(c, intencao(c, i.id, 0, false)))
        p.edit().putStringSet("ids", vivos).apply()
    }

    /** Soneca ou cobrança: toca de novo daqui a [min] minutos, sem mexer no horário normal. */
    fun deNovo(c: Context, i: Item, min: Long, vez: Int, seg: Long = 0, conf: Boolean = false) = marcar(c, LocalDateTime.now().plusMinutes(min).plusSeconds(seg), i.alarme, pi(c, intencao(c, i.id, vez, true, conf)))

    /** Marcou feito: some o aviso e a próxima cobrança de tudo o que falava disso. */
    fun resolver(c: Context, chave: String) = tirar(c, Dados.itens().filter { it.chave == chave }.map { it.id } + chave)
    fun tirar(c: Context, ids: List<String>) {
        ids.forEach { cancelarExtra(c, it) }
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.notification.extras.getString(ITEM) in ids }.forEach { nm.cancel(it.tag, it.id) }
    }
    fun cobrando(c: Context) = c.getSystemService(NotificationManager::class.java).activeNotifications.any { it.tag == COBRA }

    fun cancelarExtra(c: Context, id: String) = c.getSystemService(AlarmManager::class.java).cancel(pi(c, intencao(c, id, 0, true)))

    fun acao(c: Context, acao: String, id: String): PendingIntent =
        PendingIntent.getBroadcast(c, 0, Intent(c, AcaoReceiver::class.java).setAction("$acao:$id").putExtra("acao", acao).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun avisar(c: Context, i: Item, vez: Int) {
        val k = i.cobra; val (titulo, texto) = Regras.fala(i, vez, Dados::fez)
        val n = Notification.Builder(c, if (k.tema.isEmpty()) AVISOS else COBRA)
            .setSmallIcon(R.drawable.ic_aviso).setColor(VERDE)
            .setContentTitle(titulo).setContentText(texto).setStyle(Notification.BigTextStyle().bigText(texto))
            .setCategory(Notification.CATEGORY_REMINDER).setGroup(if (k.tema.isEmpty()) i.id else COBRA) // grupo próprio: senão o Android junta com o aviso fixo e esconde os botões
            .setContentIntent(abrirApp(c, k.aba)).setAutoCancel(true).addExtras(Bundle().apply { putString(ITEM, i.id) })
        fun botao(t: String, pi: PendingIntent) = n.addAction(Notification.Action.Builder(null, t, pi).build())
        if (k.estuda) botao("Começar 1 hora", acao(c, "estuda", i.id))
        else if (i.meta) botao(k.botao.ifEmpty { "Feito" }, acao(c, "feito", i.id))
        else if (k.botao.isNotEmpty()) botao(k.botao, abrirApp(c, k.aba))
        if (k.adia > 0) botao(if (k.adia == 60) "Daqui a 1 hora" else if (k.tema.isEmpty()) "Adiar ${k.adia} min" else "Daqui a ${k.adia} min", acao(c, "adiar", i.id))
        if (k.tema.isNotEmpty() && k.tema != "placar") botao("Hoje não", acao(c, "hoje-nao", i.id))
        // Uma cobrança por vez na cortina: com duas, o Android junta tudo num grupo e esconde os botões. A que ficou para trás volta sozinha.
        c.getSystemService(NotificationManager::class.java).notify(if (k.tema.isEmpty()) i.id else COBRA, 1, n.build())
    }
}

class DisparoReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id") ?: return
        val vez = i.getIntExtra("vez", 0)
        Agenda.reagendar(c)
        val item = Dados.item(id)?.takeIf { it.ativo } ?: return
        val agora = LocalDateTime.now()
        if (item.meta && Dados.fez(item.chave) || Dados.calado(item.cobra.tema) || Regras.passou(item, agora)) return
        if (!item.alarme && item !== Dados.TESTE && item.barra == 0) {
            // Estudando com o celular longe: nada interrompe, e a cobrança vem quando o tempo acaba. No descanso, quem chama para o próximo bloco é ele.
            val r = Dados.corrida; val falta = r?.let { it.fim - System.currentTimeMillis() } ?: 0L
            if (falta > 0 && (r!!.tipo == Tempo.ESTUDO || r.tipo == Tempo.DESCANSO && item.cobra.estuda)) return Agenda.deNovo(c, item, falta / 60_000L + 1, vez)
            if (item.cobra.tema == "cutucada" && Agenda.cobrando(c)) return Agenda.deNovo(c, item, 20, vez)
        }
        Log.i("Central", "disparo $id vez=$vez alarme=${item.alarme}")
        Diario.anotar("tocou a hora: ${if (item.alarme) "alarme" else if (item.cobra.tema.isEmpty()) "aviso" else "cobrança"} das ${item.hora}${if (vez > 0) ", vez ${vez + 1}" else ""}")
        if (item.alarme || item === Dados.TESTE) {
            c.startForegroundService(Intent(c, AlarmeService::class.java).putExtra("id", id).putExtra("vez", vez).putExtra("conf", i.getBooleanExtra("conf", false)))
        } else if (item.barra > 0) Tempo.comecar(c, Tempo.CAMA, item.titulo, item.barra)
        else {
            Agenda.avisar(c, item, vez)
            Regras.volta(item, vez, agora)?.let { Agenda.deNovo(c, item, it, vez + 1) }
        }
    }
}

class AcaoReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id") ?: return
        val item = Dados.item(id)
        when (i.getStringExtra("acao")) {
            "feito" -> { if (id.startsWith("ag-")) Calendario.anotar(c, id, "feito ${LocalDateTime.now().toString().take(16).replace('T', ' ')}") else Dados.marcar(item?.chave ?: id, true); Agenda.resolver(c, item?.chave ?: id) }
            "adiar" -> { Agenda.tirar(c, listOf(id)); if (item != null) { Agenda.deNovo(c, item, item.cobra.adia.toLong(), 1); if (id.startsWith("ag-")) Calendario.anotar(c, id, "adiado ${LocalDate.now()}") } }
            "hoje-nao" -> {
                val tema = item?.cobra?.tema.orEmpty(); if (tema.isNotEmpty()) Dados.calar(tema)
                Agenda.tirar(c, Dados.itens().filter { it.cobra.tema == tema }.map { it.id } + id)
                if (id.startsWith("ag-")) Calendario.anotar(c, id, "adiado ${LocalDate.now()}")
            }
            "estuda" -> { Agenda.tirar(c, listOf(id)); Tempo.comecar(c, Tempo.ESTUDO, item?.titulo ?: "Estudo 1 hora", 60, item?.chave.orEmpty()) }
            "tempo-fim" -> Tempo.fim(c)
            "tempo-parar" -> Tempo.parar(c)
            "tempo-estudo" -> Tempo.comecar(c, Tempo.ESTUDO, "Estudo 1 hora", 60)
            // Um toque só, com o app já aberto: a trava fecha por cima no segundo seguinte.
            "trancar" -> { Dados.mudar { it.copy(freio = it.freio.copy(tranca = System.currentTimeMillis() + 3_600_000L)) }; FreioService.ajustar(c) }
        }
    }
}

class SistemaReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Diario.anotar("sistema: ${i.action?.substringAfterLast('.')}")
        Agenda.reagendar(c)
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) FreioService.ajustar(c)
    }
}
