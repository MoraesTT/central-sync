package br.central.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Um pedaço do placar do dia: um nome e o que conta para ele. */
data class Placar(val nome: String, val ids: List<String>)

/** Como um aviso insiste e que botões tem. O padrão é o de um aviso comum. */
data class Cobranca(
    /** O que "Hoje não" cala até amanhã; vazio = aviso comum, sem esse botão. */
    val tema: String = "",
    val cada: Int = 20,
    val vezes: Int = 3,
    /** Depois desta hora não cobra mais no dia. */
    val ate: LocalTime? = null,
    /** O que fica feito ao marcar, quando não é o próprio item: vários avisos podem falar da mesma coisa. */
    val alvo: String = "",
    /** O que dizer da segunda vez em diante. */
    val frases: List<String> = emptyList(),
    /** Texto do primeiro botão. Marca feito se o item é meta; senão, abre a aba. */
    val botao: String = "",
    /** O primeiro botão começa uma hora de estudo. */
    val estuda: Boolean = false,
    /** Minutos do botão de adiar; 0 = sem ele. */
    val adia: Int = 10,
    val aba: String = "hoje",
    /** Preenche {n} e {placar} no título e no texto, na hora de avisar. */
    val placar: List<Placar> = emptyList(),
)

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
    /** Toca só neste dia. */
    val uma: LocalDate? = null,
    /** Não toca neste dia. */
    val pula: LocalDate? = null,
    /** Só desliga cumprindo as missões: o aviso do alarme fica sem os botões de parar e adiar. */
    val codigo: Boolean = false,
    /** Uma das missões é ler um código. */
    val camera: Boolean = false,
    /** Arquivo do toque; vazio = o de sempre. */
    val som: String = "",
    /** Em vez de um aviso parado, uma barra que anda por estes minutos. */
    val barra: Int = 0,
    /** Segundos até o som do alarme chegar ao volume cheio; 0 = já começa alto. */
    val sobe: Int = 0,
    val cobra: Cobranca = Cobranca(),
) {
    /** O nome com que o feito fica guardado. */
    val chave get() = cobra.alvo.ifEmpty { id }
    fun valeEm(d: LocalDate) = d != pula && (if (uma != null) d == uma else dias.isEmpty() || d.dayOfWeek.value in dias)
}

/** limite: minutos por dia; 0 = não abre nunca. */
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
    val barrarReels: Boolean = true,
    val apps: List<AppFreado> = emptyList(),
    val janelas: List<Janela> = emptyList(),
    /** "Trancar agora": até quando, em milissegundos. */
    val tranca: Long = 0,
    /** De quantos em quantos minutos, somando todos os apps da lista, tirar a pessoa do app; 0 = nunca. Vale também com o bloqueio desligado. */
    val puxao: Int = 0,
    /** A bronca, "título|texto", uma por vez. */
    val frases: List<String> = emptyList(),
    val rumos: List<Rumo> = emptyList(),
)

/** O que fazer em vez do app, conforme a hora. [aba] = onde o botão leva; "estudo" começa um bloco de 1 hora. */
data class Rumo(val quando: Janela, val textos: List<String>, val botao: String = "", val aba: String = "")

/** Regra mais frouxa que só passa a valer em [em] (milissegundos). */
data class Depois(val em: Long, val freio: Freio)

data class Config(val link: String, val itens: List<Item>, val freio: Freio, val frases: List<String>, val versao: Int = 0, val depois: List<Depois> = emptyList())

/** Por que o app está bloqueado. Não há botão de abrir: só passa quando a causa acaba. */
enum class Motivo { LIMITE, HORARIO, TRANCADO }

object Regras {
    /** Hora de tirar do app: [soma] e [ultima] em segundos de hoje, na lista inteira. */
    fun chega(cada: Int, soma: Long, ultima: Long) = cada > 0 && soma - ultima >= cada * 60L
    fun rumo(f: Freio, t: LocalDateTime) = f.rumos.firstOrNull { it.quando.contem(t) }
    fun <T> vez(l: List<T>, n: Int): T? = if (l.isEmpty()) null else l[(n - 1).coerceAtLeast(0) % l.size]

    /** Minutos até cobrar de novo; null = chega por hoje. */
    fun volta(i: Item, vez: Int, agora: LocalDateTime): Long? {
        if (!i.cobrar || vez >= i.cobra.vezes) return null
        val t = agora.plusMinutes(i.cobra.cada.toLong())
        return if (t.toLocalDate() != agora.toLocalDate() || passou(i, t)) null else i.cobra.cada.toLong()
    }
    fun passou(i: Item, t: LocalDateTime) = i.cobra.ate?.let { t.toLocalTime() >= it } == true

    /** Título e texto do aviso na vez [vez] (0 = a primeira). As frases se revezam, e da terceira vez em diante ele conta quantas já foram. */
    fun fala(i: Item, vez: Int, feito: (String) -> Boolean): Pair<String, String> {
        val k = i.cobra; val ids = k.placar.flatMap { it.ids }; val (sim, nao) = k.placar.partition { it.ids.all(feito) }
        val placar = listOfNotNull(sim.takeIf { it.isNotEmpty() }?.joinToString(", ", "Feito: ", ".") { it.nome },
            nao.takeIf { it.isNotEmpty() }?.joinToString(", ", "Falta: ", ".") { it.nome + if (it.ids.size > 1) " (${it.ids.count(feito)} de ${it.ids.size})" else "" }).joinToString(" ")
        fun poe(s: String) = s.replace("{n}", "${ids.count(feito)} de ${ids.size}").replace("{placar}", placar)
        val base = if (vez > 0 && k.frases.isNotEmpty()) k.frases[(vez - 1) % k.frases.size] else i.texto
        return poe(if (vez > 0 && i.meta && !i.titulo.endsWith("?")) "Ainda falta: ${i.titulo}" else i.titulo) to (poe(base) + if (vez > 1) " Já avisei $vez vezes." else "").trim()
    }

    /** Quanto do volume do alarme sai [ms] depois de começar. Sobe em decibéis (30 deles), que é como o ouvido sente. */
    fun ganho(ms: Long, sobe: Int): Float = if (sobe <= 0 || ms >= sobe * 1000L) 1f else Math.pow(10.0, -1.5 * (1 - ms.coerceAtLeast(0) / (sobe * 1000.0))).toFloat()

    /**
     * Evento da agenda com "#cobrar" na descrição: cobra na hora dele e, sem "[feito", na mesma hora dos sete dias seguintes, menos nos dias com "[adiado".
     * [hora] null = dia inteiro. O texto nunca repete a descrição, que pode ter dado de cliente.
     */
    fun daAgenda(ev: Long, titulo: String, dia: LocalDate, hora: LocalTime?, descricao: String, agora: LocalDateTime): Item? {
        if ("#cobrar" !in descricao || "[feito" in descricao) return null
        val h = hora ?: LocalTime.of(10, 0); val ultimo = dia.plusDays(7); val hoje = agora.toLocalDate()
        val d = generateSequence(maxOf(dia, hoje)) { it.plusDays(1) }.takeWhile { it <= ultimo }.firstOrNull { it.atTime(h) > agora && "[adiado $it]" !in descricao }
        return Item("ag-$ev", titulo.ifBlank { "Compromisso" }, if (hoje <= dia) "É hoje." else "Era para ${"%02d/%02d".format(dia.dayOfMonth, dia.monthValue)}.", h, meta = true, cobrar = true, uma = d ?: ultimo,
            cobra = Cobranca("ag-$ev", cada = 60, vezes = 4, ate = LocalTime.of(22, 30).takeIf { it > h }, adia = 60, aba = "agenda"))
    }

    /** Próxima vez que o item toca, estritamente depois de [agora]. */
    fun proxima(i: Item, agora: LocalDateTime): LocalDateTime? {
        if (!i.ativo) return null
        for (n in 0..14L) {
            val d = agora.toLocalDate().plusDays(n)
            val t = d.atTime(i.hora)
            if (i.valeEm(d) && t > agora) return t
        }
        return null
    }

    /** null = deixa abrir. */
    fun decidir(f: Freio, pkg: String, agora: LocalDateTime, usoSeg: Long): Motivo? {
        val app = f.apps.firstOrNull { it.pkg == pkg && it.ativo }
        if (app == null) return null
        if (f.ligado && app.limite == 0) return Motivo.LIMITE
        // Quem trancou de propósito trancou, mesmo com o bloqueio do dia desligado.
        if (f.tranca > ms(agora)) return Motivo.TRANCADO
        if (!f.ligado) return null
        if (f.janelas.any { it.contem(agora) }) return Motivo.HORARIO
        return if (usoSeg >= app.limite * 60L) Motivo.LIMITE else null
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

    private fun ms(t: LocalDateTime) = t.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Quando o app volta a abrir de verdade, somando trava, horário e limite do dia; null = não abre. */
    fun abreEm(f: Freio, pkg: String, agora: LocalDateTime, usoSeg: Long): LocalDateTime? {
        if (decidir(f, pkg, agora, usoSeg) == null) return agora
        var t = agora.truncatedTo(ChronoUnit.MINUTES)
        repeat(4320) { t = t.plusMinutes(1); if (decidir(f, pkg, t, if (t.toLocalDate() == agora.toLocalDate()) usoSeg else 0) == null) return t }
        return null
    }

    /** Aplica as regras cuja espera já acabou. */
    fun vencer(c: Config, agoraMs: Long): Config = c.depois.lastOrNull { it.em <= agoraMs }?.let { v -> c.copy(freio = v.freio.copy(tranca = c.freio.tranca), depois = c.depois.filter { it.em > agoraMs }) } ?: c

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

    fun lerItem(it: JSONObject) = Item(
        it.getString("id"), it.getString("titulo"), it.optString("texto"), LocalTime.parse(it.getString("hora")),
        dias(it.optJSONArray("dias")), it.optString("tipo") == "alarme", it.optBoolean("meta"), it.optBoolean("cobrar"), it.optBoolean("ativo", true),
        dia(it, "uma"), dia(it, "pula"), it.optBoolean("codigo"), it.optBoolean("camera"), it.optString("som"), it.optInt("barra"),
        it.optInt("sobe"), lerCobra(it.optJSONObject("cobra")),
    )
    private fun textos(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    private fun lerCobra(o: JSONObject?) = if (o == null) Cobranca() else Cobranca(
        o.optString("tema"), o.optInt("cada", 20).coerceAtLeast(1), o.optInt("vezes", 3), o.optString("ate").takeIf { it.length == 5 }?.let(LocalTime::parse), o.optString("alvo"), textos(o.optJSONArray("frases")),
        o.optString("botao"), o.optBoolean("estuda"), o.optInt("adia", 10), o.optString("aba").ifEmpty { "hoje" }, o.optJSONArray("placar").objetos().map { Placar(it.getString("nome"), textos(it.optJSONArray("ids"))) },
    )
    private fun cobra(k: Cobranca) = JSONObject().put("tema", k.tema).put("cada", k.cada).put("vezes", k.vezes).put("ate", k.ate?.toString() ?: "").put("alvo", k.alvo).put("frases", JSONArray(k.frases))
        .put("botao", k.botao).put("estuda", k.estuda).put("adia", k.adia).put("aba", k.aba).put("placar", JSONArray(k.placar.map { JSONObject().put("nome", it.nome).put("ids", JSONArray(it.ids)) }))
    private fun dia(o: JSONObject, k: String) = o.optString(k).takeIf { it.length == 10 }?.let(LocalDate::parse)

    private fun janela(o: JSONObject) = Janela(o.optString("nome"), LocalTime.parse(o.getString("de")), LocalTime.parse(o.getString("ate")), dias(o.optJSONArray("dias")), o.optBoolean("ativo", true))
    private fun janela(j: Janela) = JSONObject().put("nome", j.nome).put("de", j.de.toString()).put("ate", j.ate.toString()).put("dias", JSONArray(j.dias.sorted())).put("ativo", j.ativo)
    fun lerFreio(f: JSONObject) = Freio(
        f.optBoolean("ligado", true), f.optBoolean("barrarReels", true),
        f.optJSONArray("apps").objetos().map { AppFreado(it.getString("pkg"), it.getString("nome"), it.optInt("limite", 20), it.optBoolean("ativo", true)) },
        f.optJSONArray("janelas").objetos().map(::janela),
        f.optLong("tranca"), f.optInt("puxao"), textos(f.optJSONArray("frases")),
        f.optJSONArray("rumos").objetos().map { Rumo(janela(it), textos(it.optJSONArray("textos")), it.optString("botao"), it.optString("aba")) },
    )
    fun lerDepois(a: JSONArray?) = a.objetos().map { Depois(it.getLong("em"), lerFreio(it.getJSONObject("freio"))) }.sortedBy { it.em }

    fun ler(s: String): Config {
        val o = JSONObject(s)
        val fr = o.optJSONArray("frases") ?: JSONArray()
        return Config(
            link = o.optString("link"),
            itens = o.optJSONArray("itens").objetos().map(::lerItem),
            freio = lerFreio(o.optJSONObject("freio") ?: JSONObject()),
            frases = (0 until fr.length()).map { fr.getString(it) },
            versao = o.optInt("versao"),
            depois = lerDepois(o.optJSONArray("depois")),
        )
    }

    private fun freio(f: Freio) = JSONObject().put("ligado", f.ligado).put("barrarReels", f.barrarReels).put("tranca", f.tranca).put("puxao", f.puxao).put("frases", JSONArray(f.frases))
        .put("apps", JSONArray(f.apps.map { JSONObject().put("pkg", it.pkg).put("nome", it.nome).put("limite", it.limite).put("ativo", it.ativo) }))
        .put("janelas", JSONArray(f.janelas.map(::janela)))
        .put("rumos", JSONArray(f.rumos.map { janela(it.quando).put("textos", JSONArray(it.textos)).put("botao", it.botao).put("aba", it.aba) }))

    fun gravar(c: Config): String = JSONObject()
        .put("link", c.link)
        .put("itens", JSONArray(c.itens.map {
            JSONObject().put("id", it.id).put("titulo", it.titulo).put("texto", it.texto).put("hora", it.hora.toString()).put("dias", JSONArray(it.dias.sorted()))
                .put("tipo", if (it.alarme) "alarme" else "aviso").put("meta", it.meta).put("cobrar", it.cobrar).put("ativo", it.ativo).put("codigo", it.codigo).put("camera", it.camera).put("som", it.som).put("barra", it.barra).put("sobe", it.sobe)
                .apply { if (it.cobra != Cobranca()) put("cobra", cobra(it.cobra)) }
                .apply { it.uma?.let { d -> put("uma", d.toString()) }; it.pula?.let { d -> put("pula", d.toString()) } }
        }))
        .put("freio", freio(c.freio))
        .put("depois", JSONArray(c.depois.map { JSONObject().put("em", it.em).put("freio", freio(it.freio)) }))
        .put("frases", JSONArray(c.frases))
        .put("versao", c.versao)
        .toString()

    /** Atualização do app que traz rotina nova: os alarmes do app são trocados; os criados pela pessoa, os apps e os limites ficam. */
    fun juntar(salvo: Config, novo: Config): Config = novo.copy(
        freio = novo.freio.copy(apps = salvo.freio.apps.ifEmpty { novo.freio.apps }),
        itens = novo.itens + salvo.itens.filter { s -> s.id.startsWith(MEU) && novo.itens.none { it.id == s.id } },
    )

    /** Começo do id dos alarmes que a pessoa cria. */
    const val MEU = "meu-"
}
