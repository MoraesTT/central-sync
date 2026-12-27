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

    fun canais(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(AVISOS, "Avisos e metas", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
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
        val itens = Dados.config.itens
        val vivos = itens.filter { it.ativo }.map { it.id }.toSet()
        for (id in p.getStringSet("ids", emptySet())!! - vivos) {
            am.cancel(pi(c, intencao(c, id, 0, false))); am.cancel(pi(c, intencao(c, id, 0, true)))
        }
        val agora = LocalDateTime.now()
        for (i in itens) Regras.proxima(i, agora)?.let { marcar(c, it, i.alarme, pi(c, intencao(c, i.id, 0, false))) } ?: am.cancel(pi(c, intencao(c, i.id, 0, false)))
        p.edit().putStringSet("ids", vivos).apply()
    }

    /** Soneca ou cobrança: toca de novo daqui a [min] minutos, sem mexer no horário normal. */
    fun deNovo(c: Context, i: Item, min: Long, vez: Int, seg: Long = 0, conf: Boolean = false) = marcar(c, LocalDateTime.now().plusMinutes(min).plusSeconds(seg), i.alarme, pi(c, intencao(c, i.id, vez, true, conf)))

    fun cancelarExtra(c: Context, id: String) = c.getSystemService(AlarmManager::class.java).cancel(pi(c, intencao(c, id, 0, true)))

    fun acao(c: Context, acao: String, id: String): PendingIntent =
        PendingIntent.getBroadcast(c, 0, Intent(c, AcaoReceiver::class.java).setAction("$acao:$id").putExtra("acao", acao).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun avisar(c: Context, i: Item, vez: Int) {
        val n = Notification.Builder(c, AVISOS)
            .setSmallIcon(R.drawable.ic_aviso)
            .setContentTitle(if (vez > 0) "Ainda falta: ${i.titulo}" else i.titulo)
            .setContentText(i.texto).setStyle(Notification.BigTextStyle().bigText(i.texto))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(abrirApp(c)).setAutoCancel(true)
        if (i.meta) n.addAction(Notification.Action.Builder(null, if (i.id.startsWith("com-")) "Comi" else "Feito", acao(c, "feito", i.id)).build())
        n.addAction(Notification.Action.Builder(null, "Adiar 10 min", acao(c, "adiar", i.id)).build())
        c.getSystemService(NotificationManager::class.java).notify(i.id, 1, n.build())
    }
}

class DisparoReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id") ?: return
        val vez = i.getIntExtra("vez", 0)
        Agenda.reagendar(c)
        val item = Dados.item(id)?.takeIf { it.ativo } ?: return
        if (item.meta && Dados.feitoEm(id, LocalDate.now()) != null) return
        Log.i("Central", "disparo $id vez=$vez alarme=${item.alarme}")
        Diario.anotar("tocou a hora: ${if (item.alarme) "alarme" else "aviso"} das ${item.hora}${if (vez > 0) ", vez ${vez + 1}" else ""}")
        if (item.alarme || item === Dados.TESTE) {
            c.startForegroundService(Intent(c, AlarmeService::class.java).putExtra("id", id).putExtra("vez", vez).putExtra("conf", i.getBooleanExtra("conf", false)))
        } else if (item.barra > 0) Tempo.comecar(c, Tempo.CAMA, item.titulo, item.barra)
        else {
            Agenda.avisar(c, item, vez)
            if (item.meta && item.cobrar && vez < Regras.COBRAR_VEZES) Agenda.deNovo(c, item, Regras.COBRAR_MIN, vez + 1)
        }
    }
}

class AcaoReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id") ?: return
        when (i.getStringExtra("acao")) {
            "feito" -> { Dados.marcar(id, true); Agenda.cancelarExtra(c, id) }
            "adiar" -> Dados.item(id)?.let { Agenda.deNovo(c, it, 10, 1) }
            "tempo-fim" -> return Tempo.fim(c)
            "tempo-parar" -> return Tempo.parar(c)
            "tempo-estudo" -> return Tempo.comecar(c, Tempo.ESTUDO, "Estudo 1 hora", 60)
            // Um toque só, com o app já aberto: a trava fecha por cima no segundo seguinte.
            "trancar" -> { Dados.mudar { it.copy(freio = it.freio.copy(tranca = System.currentTimeMillis() + 3_600_000L)) }; FreioService.ajustar(c); return }
        }
        c.getSystemService(NotificationManager::class.java).cancel(id, 1)
    }
}

class SistemaReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Diario.anotar("sistema: ${i.action?.substringAfterLast('.')}")
        Agenda.reagendar(c)
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) FreioService.ajustar(c)
    }
}
