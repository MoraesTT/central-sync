package br.central.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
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
        if (salvo != null) Json.ler(inicial()).let { if (it.versao > config.versao) { config = Json.juntar(config, it); p.edit().putString("config", Json.gravar(config)).apply() } }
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

    /** Regra mais frouxa que esperou 12 horas passa a valer, com a página aberta ou não. */
    fun vencer() { val c = Regras.vencer(config, System.currentTimeMillis()); if (c != config) { config = c; p.edit().putString("config", Json.gravar(c)).apply() } }

    // metas
    fun feitoEm(id: String, d: LocalDate): String? = p.getString("feito:$d:$id", null)
    fun marcar(id: String, feito: Boolean, d: LocalDate = LocalDate.now()) {
        val k = "feito:$d:$id"
        p.edit().apply { if (feito) putString(k, LocalTime.now().truncatedTo(ChronoUnit.MINUTES).toString()) else remove(k) }.apply()
        versao++
    }

    /** Feito hoje: marcado, ou bloco de estudo que correu até o fim. */
    fun fez(chave: String) = feitoEm(chave, LocalDate.now()) != null || chave in terminados()
    // "Hoje não": o assunto fica quieto até amanhã
    fun calado(tema: String) = tema.isNotEmpty() && tema in p.getStringSet("calou:${LocalDate.now()}", emptySet())!!
    fun calar(tema: String) = LocalDate.now().let { d -> p.edit().putStringSet("calou:$d", p.getStringSet("calou:$d", emptySet())!! + tema).apply() }

    // tempo correndo e o que terminou hoje
    val corrida: Corrida? get() = p.getString("corrida", null)?.let { Tempo.ler(JSONObject(it)) }
    fun correr(r: Corrida?) = p.edit().apply { if (r == null) remove("corrida") else putString("corrida", Tempo.gravar(r).toString()) }.apply()
    fun terminados(d: LocalDate = LocalDate.now()): Set<String> = p.getStringSet("terminou:$d", emptySet())!!
    fun terminou(id: String) = p.edit().putStringSet("terminou:${LocalDate.now()}", terminados() + id).apply()

    // freio
    fun confirmar(nome: String) { p.edit().putBoolean("ok:$nome", true).apply(); versao++ }
    fun confirmado(nome: String) = p.getBoolean("ok:$nome", false)

    fun uso(pkg: String, d: LocalDate = LocalDate.now()) = p.getLong("uso:$d:$pkg", 0)
    fun somarUso(pkg: String, seg: Long) { p.edit().putLong("uso:${LocalDate.now()}:$pkg", uso(pkg) + seg).apply(); versao++ }
    fun conta(nome: String, d: LocalDate = LocalDate.now()) = p.getInt("n:$d:$nome", 0)
    fun contar(nome: String) { p.edit().putInt("n:${LocalDate.now()}:$nome", conta(nome) + 1).apply(); versao++ }

    /** Por que o freio está trancado agora, olhando os apps da lista. */
    fun trancado(): Motivo? {
        val f = config.freio; val agora = LocalDateTime.now()
        return f.apps.firstNotNullOfOrNull { a -> Regras.decidir(f, a.pkg, agora, uso(a.pkg)) }
    }

    /** Cada vez que o bloqueio apareceu, até a página levar para o registro dela. */
    @Synchronized
    fun barrou(m: Motivo) {
        val l = JSONArray(p.getString("pausas", "[]")).put(JSONObject().put("t", Instant.now().toString()).put("m", m.name))
        while (l.length() > 300) l.remove(0)
        p.edit().putString("pausas", l.toString()).apply()
    }
    @Synchronized
    fun levarPausas(): String = p.getString("pausas", "[]")!!.also { p.edit().remove("pausas").apply() }

    val TESTE = Item("teste", "Teste do Prumo", "Se você está vendo isto, funciona.", LocalTime.MIDNIGHT)
    /** O que a página mandou, mais os eventos da agenda que pedem cobrança. */
    fun itens() = config.itens + Calendario.cobrancas(app)
    fun item(id: String?) = if (id == TESTE.id) TESTE else (if (id?.startsWith("ag-") == true) Calendario.cobrancas(app) else config.itens).firstOrNull { it.id == id }
}
