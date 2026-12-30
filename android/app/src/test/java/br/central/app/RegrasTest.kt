package br.central.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class RegrasTest {
    private val qua = LocalDateTime.parse("2026-12-23T10:00") // quarta
    private fun item(h: String, dias: Set<Int> = emptySet(), ativo: Boolean = true) = Item("a", "A", hora = LocalTime.parse(h), dias = dias, ativo = ativo)
    private val noite = Janela("Noite", LocalTime.of(22, 0), LocalTime.of(7, 0))
    private val freio = Freio(apps = listOf(AppFreado("ig", "IG", 20, true), AppFreado("yt", "YT", 20, false)), janelas = listOf(noite))

    @Test fun proximaVez() {
        assertEquals(LocalDateTime.parse("2026-12-23T12:30"), Regras.proxima(item("12:30"), qua))
        assertEquals(LocalDateTime.parse("2026-12-24T10:00"), Regras.proxima(item("10:00"), qua))
        assertEquals(LocalDateTime.parse("2026-12-30T09:00"), Regras.proxima(item("09:00", setOf(3)), qua))
        assertEquals(LocalDateTime.parse("2026-12-25T17:00"), Regras.proxima(item("17:00", setOf(5, 6)), qua))
        assertNull(Regras.proxima(item("12:30", ativo = false), qua))
    }

    @Test fun decisoes() {
        assertNull("dentro do limite, abre direto", Regras.decidir(freio, "ig", qua, 1199))
        assertEquals(Motivo.LIMITE, Regras.decidir(freio, "ig", qua, 1200))
        assertEquals(Motivo.HORARIO, Regras.decidir(freio, "ig", qua.withHour(23), 0))
        assertEquals("limite 0 não abre nunca", Motivo.LIMITE, Regras.decidir(freio.copy(apps = listOf(AppFreado("ig", "IG", 0, true))), "ig", qua, 0))
        assertNull(Regras.decidir(freio, "yt", qua, 9999))
        assertNull(Regras.decidir(freio, "outro", qua, 9999))
        assertNull(Regras.decidir(freio.copy(ligado = false), "ig", qua, 9999))
        assertEquals("trancar vale com o bloqueio desligado", Motivo.TRANCADO, Regras.decidir(freio.copy(ligado = false, tranca = ms(qua.plusHours(1))), "ig", qua, 0))
    }

    @Test fun janelaPassaDaMeiaNoite() {
        val sexta = noite.copy(dias = setOf(5))
        assertTrue(sexta.contem(LocalDateTime.parse("2026-12-25T23:00")))
        assertTrue(sexta.contem(LocalDateTime.parse("2026-12-26T06:59")))
        assertFalse(sexta.contem(LocalDateTime.parse("2026-12-26T07:00")))
        assertFalse(sexta.contem(LocalDateTime.parse("2026-12-25T06:00")))
    }

    @Test fun sequenciaIgnoraDiasForaDaMeta() {
        val i = item("08:00", setOf(1, 2, 3, 4, 5)); val hoje = LocalDate.parse("2026-12-21") // segunda
        val feitos = setOf("2026-12-18", "2026-12-17").map(LocalDate::parse).toSet()
        assertEquals(2, Regras.sequencia(i, hoje) { it in feitos })
        assertEquals(3, Regras.sequencia(i, hoje) { it in feitos + hoje })
    }

    @Test fun configVaiEVolta() {
        val c = Json.ler(File("src/main/assets/exemplo.json").readText())
        assertEquals(c, Json.ler(Json.gravar(c)))
    }

    @Test fun umaVezEPulado() {
        val uma = item("12:30").copy(uma = LocalDate.parse("2026-12-24"))
        assertEquals(LocalDateTime.parse("2026-12-24T12:30"), Regras.proxima(uma, qua))
        assertNull("já passou", Regras.proxima(uma, qua.plusDays(2)))
        assertEquals(LocalDateTime.parse("2026-12-24T12:30"), Regras.proxima(item("12:30").copy(pula = LocalDate.parse("2026-12-23")), qua))
        val s = item("09:00", setOf(3)).copy(pula = LocalDate.parse("2026-12-30"))
        assertEquals("pular a semana que vem não perde a outra", LocalDateTime.parse("2027-01-06T09:00"), Regras.proxima(s, qua))
        val c = Config("", listOf(uma, s.copy(id = "b", codigo = true, som = "m1.som", barra = 30)), freio.copy(tranca = 5, puxao = 5, frases = listOf("Sai daí."), rumos = listOf(Rumo(Janela("", LocalTime.of(22, 30), LocalTime.of(5, 0)), listOf("Dorme."), "Que horas deitar", "saude"))), emptyList(), 0, listOf(Depois(9, freio)))
        assertEquals(c, Json.ler(Json.gravar(c)))
    }

    @Test fun cobrancaInsisteAteMarcarOuAteAHora() {
        val i = item("06:00").copy(titulo = "Estudo 1 hora", texto = "Até 7h. Hoje: {n}.", meta = true, cobrar = true, cobra = Cobranca("estudo", cada = 10, vezes = 9, ate = LocalTime.of(7, 0), alvo = "e1", frases = listOf("Senta.", "Começa."), placar = listOf(Placar("Estudo", listOf("e1", "e2")))))
        val seis = LocalDateTime.parse("2026-12-23T06:00")
        assertEquals(10L, Regras.volta(i, 0, seis)); assertEquals(10L, Regras.volta(i, 4, seis.withMinute(40)))
        assertNull("às 7h o bloco acabou", Regras.volta(i, 5, seis.withMinute(50))); assertNull(Regras.volta(i, 9, seis))
        assertNull("não vira o dia", Regras.volta(i.copy(cobra = Cobranca(cada = 30)), 0, seis.withHour(23).withMinute(40)))
        assertNull("aviso comum não volta", Regras.volta(item("06:00"), 0, seis))
        assertTrue(Regras.passou(i, seis.withHour(7))); assertEquals("e1", i.chave)
        val f = { k: String -> k == "e2" }
        assertEquals("Estudo 1 hora" to "Até 7h. Hoje: 1 de 2.", Regras.fala(i, 0, f))
        assertEquals("Ainda falta: Estudo 1 hora" to "Senta.", Regras.fala(i, 1, f))
        assertEquals("Ainda falta: Estudo 1 hora" to "Senta. Já avisei 3 vezes.", Regras.fala(i, 3, f))
        assertEquals("pergunta fica como está", "Foi no treino?", Regras.fala(i.copy(titulo = "Foi no treino?"), 1, f).first)
        val p = item("21:15").copy(titulo = "Placar do dia: {n}", texto = "{placar}", cobra = Cobranca("placar", placar = listOf(Placar("estudo", listOf("e1", "e2")), Placar("treino", listOf("k")), Placar("Roacutan", listOf("rc")))))
        assertEquals("Placar do dia: 2 de 4" to "Feito: Roacutan. Falta: estudo (1 de 2), treino.", Regras.fala(p, 0) { it == "e2" || it == "rc" })
        assertEquals("Placar do dia: 4 de 4" to "Feito: estudo, treino, Roacutan.", Regras.fala(p, 0) { true })
        val c = Config("", listOf(i, p.copy(id = "b", sobe = 60, cobra = p.cobra.copy(botao = "Marcar", estuda = true, adia = 0, aba = "agenda"))), freio, emptyList())
        assertEquals(c, Json.ler(Json.gravar(c)))
    }

    @Test fun tiraDoAppACadaDezMinutosSomados() {
        assertFalse(Regras.chega(10, 599, 0)); assertTrue(Regras.chega(10, 600, 0))
        assertFalse("conta de novo a partir da última vez", Regras.chega(10, 1250, 655)); assertTrue(Regras.chega(10, 1255, 655)); assertFalse("nunca", Regras.chega(0, 9999, 0))
        val f = freio.copy(rumos = listOf(Rumo(Janela("", LocalTime.of(8, 0), LocalTime.of(18, 0), setOf(1, 2, 3, 4, 5)), listOf("Trabalha.")), Rumo(Janela("", LocalTime.of(22, 0), LocalTime.of(6, 0)), listOf("Dorme."))))
        assertEquals("Trabalha.", Regras.rumo(f, qua.withHour(9))!!.textos[0]); assertEquals("Dorme.", Regras.rumo(f, qua.withHour(1))!!.textos[0])
        assertNull("no sábado não manda trabalhar", Regras.rumo(f, qua.plusDays(3).withHour(9)))
        assertEquals("a", Regras.vez(listOf("a", "b"), 3)); assertEquals("a", Regras.vez(listOf("a", "b"), 0)); assertNull(Regras.vez(emptyList<String>(), 1))
    }

    @Test fun somSobeAosPoucos() {
        assertEquals(1f, Regras.ganho(0, 0)); assertEquals(1f, Regras.ganho(60_000, 60)); assertEquals(1f, Regras.ganho(999_999, 60))
        assertEquals("começa 30 dB abaixo", .0316f, Regras.ganho(0, 60), .0002f)
        assertEquals("na metade, 15", .1778f, Regras.ganho(30_000, 60), .0002f)
        assertTrue((1..60).all { Regras.ganho(it * 1000L, 60) > Regras.ganho((it - 1) * 1000L, 60) })
    }

    @Test fun eventoComCobrarNaDescricao() {
        val dia = LocalDate.parse("2026-12-23"); fun le(d: String, em: LocalDateTime = qua, h: LocalTime? = LocalTime.of(14, 0)) = Regras.daAgenda(7, "Protocolar", dia, h, d, em)
        assertNull(le("nada")); assertNull(le("#cobrar\n[feito 2026-12-23 14:10]"))
        assertEquals(LocalDateTime.parse("2026-12-23T14:00"), Regras.proxima(le("#cobrar")!!, qua)); assertEquals("É hoje.", le("#cobrar")!!.texto)
        assertEquals("a hora de hoje passou: amanhã", LocalDate.parse("2026-12-24"), le("#cobrar", qua.withHour(15))!!.uma)
        assertEquals("adiou hoje", LocalDate.parse("2026-12-24"), le("#cobrar\n[adiado 2026-12-23]")!!.uma)
        assertEquals("Era para 23/12.", le("#cobrar", qua.plusDays(2))!!.texto)
        assertEquals("dia inteiro toca às 10h", LocalTime.of(10, 0), le("#cobrar", h = null)!!.hora)
        val fim = le("#cobrar", qua.plusDays(7).withHour(15))!!; assertNull("depois de sete dias não marca mais", Regras.proxima(fim, qua.plusDays(7).withHour(15))); assertTrue(fim.ativo)
    }

    private fun ms(t: LocalDateTime) = t.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun trancarAgoraSoAbreDeVerdadeNaHora() {
        val f = freio.copy(tranca = ms(qua.plusHours(1)))
        assertEquals(Motivo.TRANCADO, Regras.decidir(f, "ig", qua, 0))
        assertEquals(qua.plusHours(1), Regras.abreEm(f, "ig", qua, 0))
        assertEquals("a trava acaba dentro do horário fechado", LocalDateTime.parse("2026-12-24T07:00"), Regras.abreEm(f.copy(tranca = ms(qua.withHour(22).withMinute(30))), "ig", qua, 0))
        assertEquals("limite do dia: só depois da meia-noite e do horário", LocalDateTime.parse("2026-12-24T07:00"), Regras.abreEm(freio, "ig", qua, 1200))
        assertNull(Regras.abreEm(freio.copy(apps = listOf(AppFreado("ig", "IG", 0, true))), "ig", qua, 0))
        assertEquals(qua, Regras.abreEm(freio, "ig", qua, 0))
    }

    @Test fun afrouxarEsperaAHora() {
        val solto = freio.copy(ligado = false); val c = Config("", emptyList(), freio.copy(tranca = 77), emptyList(), 0, listOf(Depois(100, solto), Depois(200, freio)))
        assertEquals(c, Regras.vencer(c, 99))
        val d = Regras.vencer(c, 100)
        assertEquals("a trava não some junto", solto.copy(tranca = 77), d.freio); assertEquals(1, d.depois.size)
        assertTrue(Regras.vencer(c, 500).run { this.freio.ligado && depois.isEmpty() })
    }

    @Test fun fimSegueJanelasEncostadas() {
        val f = Freio(janelas = listOf(noite, Janela("Manhã", LocalTime.of(7, 0), LocalTime.of(8, 30))))
        assertEquals(LocalDateTime.parse("2026-12-24T08:30"), Regras.fimDaJanela(f, qua.withHour(23)))
        assertNull(Regras.fimDaJanela(f, qua))
        assertNotNull(Regras.fimDaJanela(Freio(janelas = listOf(noite, Janela("Dia", LocalTime.of(7, 0), LocalTime.of(22, 0)))), qua))
    }

    @Test fun atualizacaoTrocaARotinaEGuardaOQueEDaPessoa() {
        val novo = Json.ler(File("src/main/assets/exemplo.json").readText())
        val meu = item("10:00").copy(id = Json.MEU + "1")
        val salvo = novo.copy(versao = 0, itens = listOf(item("05:30"), meu), freio = novo.freio.copy(apps = listOf(AppFreado("x", "X", 7, true)), janelas = emptyList()))
        val j = Json.juntar(salvo, novo)
        assertEquals(novo.itens + meu, j.itens); assertEquals(salvo.freio.apps, j.freio.apps)
        assertEquals(novo.freio.janelas, j.freio.janelas); assertEquals(novo.versao, j.versao)
    }
}
