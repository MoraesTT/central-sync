package br.central.app

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.AppOpsManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Process
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HORA: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM HH:mm:ss")
private fun hora(ms: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).format(HORA)

/** Últimos acontecimentos do app, para o relatório. Só o tipo: nunca título de alarme, compromisso ou dinheiro. */
object Diario {
    private const val MAX = 120
    private lateinit var app: Context
    private val p by lazy { app.getSharedPreferences("diario", Context.MODE_PRIVATE) }

    fun iniciar(c: Context) {
        app = c.applicationContext
        val antes = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            val onde = e.stackTrace.firstOrNull { it.className.startsWith("br.central") }
            try { gravar("QUEBROU: ${e.javaClass.simpleName} em ${onde?.fileName ?: "?"}:${onde?.lineNumber ?: 0}").commit() } catch (_: Exception) { }
            antes?.uncaughtException(t, e)
        }
    }

    @Synchronized
    private fun gravar(texto: String) = p.edit().putString("l", (linhas() + "${LocalDateTime.now().format(HORA)} $texto").takeLast(MAX).joinToString("\n"))
    fun anotar(texto: String) = gravar(texto).apply()
    fun linhas() = p.getString("l", "")!!.split('\n').filter { it.isNotEmpty() }
}

/** O texto que a pessoa manda para conferirmos o app sem o celular na mão. */
object Relatorio {
    /** Um dado que falhe não derruba o resto. */
    private fun tenta(f: () -> Any?): String = try { f()?.toString() ?: "não sei" } catch (e: Exception) { "não deu para ler (${e.javaClass.simpleName})" }
    private fun sim(b: Boolean) = if (b) "sim" else "NÃO"

    fun texto(a: MainActivity): String = buildString {
        fun parte(t: String) = append("\n").append(t).append("\n")
        fun linha(n: String, v: String) = append("- ").append(n).append(": ").append(v).append("\n")
        val cfg = Dados.config
        append("RELATÓRIO DO PRUMO, ${LocalDateTime.now().format(HORA)}\nSem dados de dinheiro, nomes de alarmes ou compromissos.\n")
        parte("Celular")
        linha("Versão do app", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.FLAVOR})")
        linha("Aparelho", "${Build.MANUFACTURER} ${Build.MODEL}")
        linha("Sistema", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.VERSION.INCREMENTAL}")
        linha("Página do sistema (WebView)", tenta { android.webkit.WebView.getCurrentWebViewPackage()?.versionName })
        if (Build.VERSION.SDK_INT >= 30) linha("Instalado por", tenta { a.packageManager.getInstallSourceInfo(a.packageName).let { "${it.installingPackageName}" + if (Build.VERSION.SDK_INT >= 33) ", origem ${it.packageSource}" else "" } })

        parte("Permissões")
        pendencias(a).forEach { linha(it.nome, sim(it.ok) + if (it.confirmar != null) " (dito por você)" else "") }
        if (Build.VERSION.SDK_INT >= 36) linha("Notificação ao vivo", tenta { sim(a.getSystemService(android.app.NotificationManager::class.java).canPostPromotedNotifications()) })
        // 0 = permitido; outro número = o Android ainda segura "acesso ao uso" e parecidos.
        if (Build.VERSION.SDK_INT >= 33) linha("Configurações restritas", tenta { a.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow("android:access_restricted_settings", Process.myUid(), a.packageName) })

        parte("Bloqueio")
        linha("Ligado", sim(cfg.freio.ligado))
        linha("Aviso de tempo", cfg.freio.puxao.let { if (it == 0) "desligado" else "a cada $it min somados, ${Dados.conta("chega")} hoje" })
        linha("Serviço", FreioService.ultimaVolta.let { if (it == 0L) "PARADO" else "rodando, última volta ${hora(it)}" })
        linha("Trancado agora", Dados.trancado()?.name ?: "não")
        cfg.freio.janelas.filter { it.ativo }.forEach { linha("Horário", "${it.de} às ${it.ate}") }
        cfg.freio.apps.forEach { linha(it.nome, if (it.ativo) "${Dados.uso(it.pkg) / 60} de ${it.limite} min hoje" else "livre") }

        parte("Alarmes e avisos")
        linha("Alarme exato", sim(Agenda.podeExato(a)))
        linha("Próximo despertador do celular", tenta { a.getSystemService(AlarmManager::class.java).nextAlarmClock?.let { hora(it.triggerTime) } ?: "nenhum" })
        linha("Volume do alarme", tenta { a.getSystemService(AudioManager::class.java).let { "${it.getStreamVolume(AudioManager.STREAM_ALARM)} de ${it.getStreamMaxVolume(AudioManager.STREAM_ALARM)}" } })
        cfg.itens.sortedBy { it.hora }.forEachIndexed { n, i ->
            linha("${n + 1}", "${i.hora} ${if (i.alarme) "alarme" else "aviso"}, " + if (i.ativo) "próximo ${Regras.proxima(i, LocalDateTime.now())?.format(HORA) ?: "nenhum"}" else "desligado")
        }

        if (Build.VERSION.SDK_INT >= 30) {
            parte("Últimas vezes que o app fechou")
            append(tenta { a.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 6).joinToString("\n") { "- ${hora(it.timestamp)} ${MOTIVOS[it.reason] ?: "motivo ${it.reason}"}" }.ifEmpty { "- nenhuma" } }).append("\n")
        }
        parte("Acontecimentos")
        append(Diario.linhas().takeLast(60).joinToString("\n").ifEmpty { "nenhum" }).append("\n")
    }

    /** ApplicationExitInfo: os que interessam para saber se foi o app que quebrou ou o sistema que derrubou. */
    private val MOTIVOS = mapOf(1 to "fechou sozinho", 2 to "derrubado por sinal", 3 to "faltou memória", 4 to "QUEBROU", 5 to "QUEBROU (nativo)", 6 to "TRAVOU", 8 to "permissão mudou", 9 to "gasto demais", 10 to "fechado por você", 11 to "app parado à força", 13 to "sistema derrubou", 16 to "app atualizado")
}
