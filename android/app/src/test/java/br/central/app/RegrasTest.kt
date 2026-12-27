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
        val c = Config("", listOf(uma, s.copy(id = "b", codigo = true, som = "m1.som", barra = 30)), freio.copy(tranca = 5, puxao = 5, frases = listOf("Sai daí.")), emptyList(), 0, listOf(Depois(9, freio)))
        assertEquals(c, Json.ler(Json.gravar(c)))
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
