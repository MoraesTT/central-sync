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
        assertEquals(Motivo.ENTRADA, Regras.decidir(freio, "ig", qua, 0, null))
        assertEquals(Motivo.LIMITE, Regras.decidir(freio, "ig", qua, 1200, null))
        assertEquals(Motivo.HORARIO, Regras.decidir(freio, "ig", qua.withHour(23), 0, null))
        assertEquals("liberado não passa do limite", Motivo.LIMITE, Regras.decidir(freio, "ig", qua, 1200, qua.plusMinutes(1)))
        assertNull(Regras.decidir(freio, "ig", qua, 600, qua.plusMinutes(1)))
        assertEquals(Motivo.HORARIO, Regras.decidir(freio, "ig", qua.withHour(23), 0, qua.withHour(23).plusMinutes(3)))
        assertEquals(Motivo.ESTUDANDO, Regras.decidir(freio, "ig", qua, 0, null, estudando = true))
        assertEquals(Motivo.ANTES, Regras.decidir(freio.copy(antesMin = 60), "ig", qua, 0, null, estudoMin = 59))
        assertEquals(Motivo.ENTRADA, Regras.decidir(freio.copy(antesMin = 60), "ig", qua, 0, null, estudoMin = 60))
        assertEquals(Motivo.ENTRADA, Regras.decidir(freio, "ig", qua, 0, qua))
        assertNull(Regras.decidir(freio, "yt", qua, 9999, null))
        assertNull(Regras.decidir(freio, "outro", qua, 9999, null))
        assertNull(Regras.decidir(freio.copy(ligado = false), "ig", qua, 9999, null))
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

    @Test fun fimSegueJanelasEncostadas() {
        val f = Freio(janelas = listOf(noite, Janela("Manhã", LocalTime.of(7, 0), LocalTime.of(8, 30))))
        assertEquals(LocalDateTime.parse("2026-12-24T08:30"), Regras.fimDaJanela(f, qua.withHour(23)))
        assertNull(Regras.fimDaJanela(f, qua))
        assertNotNull(Regras.fimDaJanela(Freio(janelas = listOf(noite, Janela("Dia", LocalTime.of(7, 0), LocalTime.of(22, 0)))), qua))
    }

    @Test fun atualizacaoGuardaOQueAPessoaMudou() {
        val novo = Json.ler(File("src/main/assets/exemplo.json").readText())
        val salvo = novo.copy(versao = 0, estudo = Estudo(), itens = novo.itens.map { it.copy(hora = LocalTime.of(9, 9)) } + item("10:00"), freio = novo.freio.copy(apps = listOf(AppFreado("x", "X", 7, true)), janelas = emptyList()))
        val j = Json.juntar(salvo, novo)
        assertEquals(salvo.itens, j.itens); assertEquals(salvo.freio.apps, j.freio.apps)
        assertEquals(novo.freio.janelas, j.freio.janelas); assertEquals(novo.estudo, j.estudo); assertEquals(novo.versao, j.versao)
    }

    private val hoje = LocalDate.parse("2026-12-23")
    private val prova = Prova("P", "", null, 65, "", listOf(Materia("Const", 10), Materia("Port", 8), Materia("Geo", 5)))
    private fun s(m: String, dias: Long, f: Int, c: Int) = Sessao(hoje.minusDays(dias), m, 50, f, c)

    @Test fun sugereOQueRendeMais() {
        assertEquals("Const", Contas.sugerir(prova, emptyList(), hoje)!!.materia.nome)
        assertEquals("Port", Contas.sugerir(prova, listOf(s("Const", 0, 40, 36), s("Port", 3, 40, 16), s("Geo", 3, 40, 38)), hoje)!!.materia.nome)
    }

    @Test fun notaSoComDadosDeTodas() {
        val a = listOf(s("Const", 1, 20, 10), s("Port", 1, 20, 20))
        assertNull(Contas.nota(prova, a))
        assertEquals(5 + 8 + 2.5, Contas.nota(prova, a + s("Geo", 1, 30, 15))!!, 0.001)
    }

    @Test fun erroVoltaEm1e7e30() {
        val r = Revisao("a", "Const", "x", 0, hoje)
        val r1 = Contas.revisar(r, true, hoje)!!; assertEquals(hoje.plusDays(7), r1.para)
        val r2 = Contas.revisar(r1, true, hoje)!!; assertEquals(hoje.plusDays(30), r2.para)
        assertNull(Contas.revisar(r2, true, hoje)); assertEquals(hoje.plusDays(1), Contas.revisar(r2, false, hoje)!!.para)
    }
}
