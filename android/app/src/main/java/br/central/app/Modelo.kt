package br.central.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Um aviso ou alarme. dias: 1 = segunda … 7 = domingo; vazio = todo dia. */
data class Item(
    val id: String,
    val titulo: String,
    val texto: String = "",
    val hora: LocalTime,
    val dias: Set<Int> = emptySet(),
    val alarme: Boolean = false,
    /** Entra na lista "Hoje" com check. */
    val meta: Boolean = false,
    /** Avisa de novo enquanto a meta não for marcada. */
    val cobrar: Boolean = false,
    val ativo: Boolean = true,
    /** Marca sozinha quando o estudo do dia chega a tantos minutos. 0 = só na mão. */
    val estudoMin: Int = 0,
) {
    fun valeEm(d: LocalDate) = dias.isEmpty() || d.dayOfWeek.value in dias
}

data class AppFreado(val pkg: String, val nome: String, val limite: Int, val ativo: Boolean)

data class Janela(val nome: String, val de: LocalTime, val ate: LocalTime, val dias: Set<Int> = emptySet(), val ativo: Boolean = true) {
    /** Uma janela que passa da meia-noite pertence ao dia em que começou. */
    fun contem(t: LocalDateTime): Boolean {
        if (!ativo) return false
        val h = t.toLocalTime()
        fun dia(d: LocalDate) = dias.isEmpty() || d.dayOfWeek.value in dias
        if (de == ate) return false
        if (de < ate) return h >= de && h < ate && dia(t.toLocalDate())
        return (h >= de && dia(t.toLocalDate())) || (h < ate && dia(t.toLocalDate().minusDays(1)))
    }
}

data class Freio(
    val ligado: Boolean = true,
    /** Segundos de espera antes de poder abrir. */
    val espera: Int = 15,
    /** Minutos liberados por vez. */
    val sessao: Int = 5,
    val barrarReels: Boolean = true,
    /** Os apps só abrem depois de tantos minutos de estudo no dia. 0 = desligado. */
    val antesMin: Int = 0,
    val apps: List<AppFreado> = emptyList(),
    val janelas: List<Janela> = emptyList(),
)

data class Config(val link: String, val itens: List<Item>, val freio: Freio, val frases: List<String>, val estudo: Estudo = Estudo(), val versao: Int = 0)

enum class Motivo {
    ENTRADA, LIMITE, HORARIO, ESTUDANDO, ANTES;

    /** Sem botão de abrir: só passa quando a causa acaba. */
    val tranca get() = this != ENTRADA
}

object Regras {
    /** Minutos entre pedir para mexer no freio trancado e poder mexer, e quanto tempo ele fica aberto. */
    const val DESTRANCA_ESPERA = 10L
    const val DESTRANCA_DURA = 5L
    const val COBRAR_MIN = 20L
    const val COBRAR_VEZES = 3

    /** Próxima vez que o item toca, estritamente depois de [agora]. */
    fun proxima(i: Item, agora: LocalDateTime): LocalDateTime? {
        if (!i.ativo) return null
        for (n in 0..7L) {
            val d = agora.toLocalDate().plusDays(n)
            val t = d.atTime(i.hora)
            if (i.valeEm(d) && t > agora) return t
        }
        return null
    }

    /** null = deixa abrir. */
    fun decidir(f: Freio, pkg: String, agora: LocalDateTime, usoSeg: Long, liberadoAte: LocalDateTime?, estudando: Boolean = false, estudoMin: Int = 0): Motivo? {
        val app = f.apps.firstOrNull { it.pkg == pkg && it.ativo }
        if (!f.ligado || app == null) return null
        if (estudando) return Motivo.ESTUDANDO
        if (f.janelas.any { it.contem(agora) }) return Motivo.HORARIO
        if (estudoMin < f.antesMin) return Motivo.ANTES
        if (usoSeg >= app.limite * 60L) return Motivo.LIMITE
        if (liberadoAte != null && agora < liberadoAte) return null
        return Motivo.ENTRADA
    }

    /** Fim do bloqueio por horário, seguindo pelas janelas encostadas uma na outra. */
    fun fimDaJanela(f: Freio, agora: LocalDateTime): LocalDateTime? {
        var t = agora
        repeat(20) {
            val j = f.janelas.firstOrNull { it.contem(t) } ?: return if (t == agora) null else t
            val fim = t.toLocalDate().atTime(j.ate)
            t = if (fim > t) fim else fim.plusDays(1)
        }
        return t
    }

    /** Dias seguidos com a meta marcada. O dia de hoje só conta se já estiver feito, e não quebra a sequência. */
    fun sequencia(i: Item, hoje: LocalDate, feito: (LocalDate) -> Boolean): Int {
        var n = if (feito(hoje)) 1 else 0
        var d = hoje.minusDays(1)
        for (k in 0 until 400) {
            if (i.valeEm(d)) { if (feito(d)) n++ else break }
            d = d.minusDays(1)
        }
        return n
    }
}

object Json {
    private fun dias(a: JSONArray?) = buildSet { if (a != null) for (k in 0 until a.length()) add(a.getInt(k)) }
    private fun JSONArray?.objetos() = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

    fun ler(s: String): Config {
        val o = JSONObject(s)
        val f = o.optJSONObject("freio") ?: JSONObject()
        val fr = o.optJSONArray("frases") ?: JSONArray()
        return Config(
            link = o.optString("link"),
            itens = o.optJSONArray("itens").objetos().map {
                Item(
                    it.getString("id"), it.getString("titulo"), it.optString("texto"), LocalTime.parse(it.getString("hora")),
                    dias(it.optJSONArray("dias")), it.optString("tipo") == "alarme", it.optBoolean("meta"), it.optBoolean("cobrar"), it.optBoolean("ativo", true), it.optInt("estudoMin"),
                )
            },
            freio = Freio(
                f.optBoolean("ligado", true), f.optInt("espera", 15), f.optInt("sessao", 5), f.optBoolean("barrarReels", true), f.optInt("antesMin"),
                f.optJSONArray("apps").objetos().map { AppFreado(it.getString("pkg"), it.getString("nome"), it.optInt("limite", 20), it.optBoolean("ativo", true)) },
                f.optJSONArray("janelas").objetos().map { Janela(it.getString("nome"), LocalTime.parse(it.getString("de")), LocalTime.parse(it.getString("ate")), dias(it.optJSONArray("dias")), it.optBoolean("ativo", true)) },
            ),
            frases = (0 until fr.length()).map { fr.getString(it) },
            estudo = lerEstudo(o.optJSONObject("estudo") ?: JSONObject()),
            versao = o.optInt("versao"),
        )
    }

    fun gravar(c: Config): String = JSONObject()
        .put("link", c.link)
        .put("itens", JSONArray(c.itens.map {
            JSONObject().put("id", it.id).put("titulo", it.titulo).put("texto", it.texto).put("hora", it.hora.toString()).put("dias", JSONArray(it.dias.sorted()))
                .put("tipo", if (it.alarme) "alarme" else "aviso").put("meta", it.meta).put("cobrar", it.cobrar).put("ativo", it.ativo).put("estudoMin", it.estudoMin)
        }))
        .put("freio", JSONObject().put("ligado", c.freio.ligado).put("espera", c.freio.espera).put("sessao", c.freio.sessao).put("barrarReels", c.freio.barrarReels).put("antesMin", c.freio.antesMin)
            .put("apps", JSONArray(c.freio.apps.map { JSONObject().put("pkg", it.pkg).put("nome", it.nome).put("limite", it.limite).put("ativo", it.ativo) }))
            .put("janelas", JSONArray(c.freio.janelas.map { JSONObject().put("nome", it.nome).put("de", it.de.toString()).put("ate", it.ate.toString()).put("dias", JSONArray(it.dias.sorted())).put("ativo", it.ativo) })))
        .put("frases", JSONArray(c.frases))
        .put("estudo", gravarEstudo(c.estudo))
        .put("versao", c.versao)
        .toString()

    private fun lerEstudo(o: JSONObject) = Estudo(
        o.optInt("metaMin", 120), o.optInt("atual"),
        o.optJSONArray("provas").objetos().map { p ->
            Prova(p.getString("nome"), p.optString("quando"), p.optString("data").takeIf { it.isNotEmpty() }?.let(LocalDate::parse), p.optInt("alvo", 70), p.optString("nota"),
                p.optJSONArray("materias").objetos().map { Materia(it.getString("nome"), it.optInt("questoes", 5)) })
        },
    )

    private fun gravarEstudo(e: Estudo) = JSONObject().put("metaMin", e.metaMin).put("atual", e.atual).put("provas", JSONArray(e.provas.map { p ->
        JSONObject().put("nome", p.nome).put("quando", p.quando).put("data", p.data?.toString() ?: "").put("alvo", p.alvo).put("nota", p.nota)
            .put("materias", JSONArray(p.materias.map { JSONObject().put("nome", it.nome).put("questoes", it.questoes) }))
    }))

    /** Atualização do app que traz regras novas: o que a pessoa já mexeu em alarmes, apps e limites fica. */
    fun juntar(salvo: Config, novo: Config): Config = salvo.copy(
        versao = novo.versao,
        estudo = if (salvo.estudo.provas.isEmpty()) novo.estudo else salvo.estudo,
        freio = salvo.freio.copy(janelas = novo.freio.janelas, antesMin = novo.freio.antesMin),
        itens = salvo.itens.map { i -> novo.itens.firstOrNull { it.id == i.id }?.let { i.copy(estudoMin = it.estudoMin) } ?: i },
    )
}
