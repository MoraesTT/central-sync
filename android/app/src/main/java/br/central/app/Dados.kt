package br.central.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Tudo fica só no aparelho. */
object Dados {
    private lateinit var p: SharedPreferences
    private lateinit var app: Context

    var config by mutableStateOf(Config("", emptyList(), Freio(), emptyList()))
        private set
    /** Muda a cada gravação de check ou de uso, para a tela se redesenhar. */
    var versao by mutableIntStateOf(0)
        private set

    fun iniciar(c: Context) {
        app = c.applicationContext
        p = app.getSharedPreferences("central", Context.MODE_PRIVATE)
        val salvo = p.getString("config", null)
        config = Json.ler(salvo ?: inicial())
        if (salvo == null) p.edit().putString("config", Json.gravar(config)).apply()
    }

    /** config.json só existe no APK montado para a pessoa; no repositório público fica o exemplo. */
    private fun inicial(): String {
        val nome = if ("config.json" in (app.assets.list("") ?: emptyArray())) "config.json" else "exemplo.json"
        return app.assets.open(nome).bufferedReader().use { it.readText() }
    }

    fun mudar(f: (Config) -> Config) {
        config = f(config)
        p.edit().putString("config", Json.gravar(config)).apply()
        Agenda.reagendar(app)
    }

    // metas
    fun feitoEm(id: String, d: LocalDate): String? = p.getString("feito:$d:$id", null)
    fun marcar(id: String, feito: Boolean, d: LocalDate = LocalDate.now()) {
        val k = "feito:$d:$id"
        p.edit().apply { if (feito) putString(k, LocalTime.now().truncatedTo(ChronoUnit.MINUTES).toString()) else remove(k) }.apply()
        versao++
    }

    // freio
    fun uso(pkg: String, d: LocalDate = LocalDate.now()) = p.getLong("uso:$d:$pkg", 0)
    fun somarUso(pkg: String, seg: Long) { p.edit().putLong("uso:${LocalDate.now()}:$pkg", uso(pkg) + seg).apply(); versao++ }
    fun conta(nome: String, d: LocalDate = LocalDate.now()) = p.getInt("n:$d:$nome", 0)
    fun contar(nome: String) { p.edit().putInt("n:${LocalDate.now()}:$nome", conta(nome) + 1).apply(); versao++ }

    fun liberadoAte(pkg: String): LocalDateTime? =
        p.getLong("lib:$pkg", 0).takeIf { it > 0 }?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }
    fun liberar(pkg: String, min: Int) = p.edit().putLong("lib:$pkg", System.currentTimeMillis() + min * 60_000L).apply()
}
