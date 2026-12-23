package br.central.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.crypto.AEADBadTagException

/** Os arquivos vêm do prova-gastos/gera.mjs, com a mesma criptografia do sync.mjs e da Central. */
class CifraTest {
    private val dir = File("build/prova-gastos")

    @Before fun gera() { assertEquals(0, ProcessBuilder("node", "../prova-gastos/gera.mjs", dir.path, "2027-02-10").inheritIO().start().waitFor()) }
    private fun arq(n: String) = File(dir, n).readText()

    @Test fun abrePacoteEBusca() {
        val p = Cifra.pacote(arq("central-celular.json"), " abcd efgh-jkmnpqrs ")
        assertEquals(1000, p.getJSONObject("docs").getJSONObject("config").getInt("limite"))
        val s = JSONObject(Cifra.busca(JSONObject(arq("inbox.enc.json")), p.getString("pem")))
        assertEquals("Mercado Açaí", s.getJSONArray("tx").getJSONObject(0).getString("description"))
    }

    @Test fun codigoErradoNaoAbre() { assertThrows(AEADBadTagException::class.java) { Cifra.pacote(arq("central-celular.json"), "ABCD-EFGH-JKMN-PQRT") } }
    @Test fun outroArquivo() { assertThrows(IllegalArgumentException::class.java) { Cifra.pacote("{\"app\":\"x\"}", "A") } }
}
