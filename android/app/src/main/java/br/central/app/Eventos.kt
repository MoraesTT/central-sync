package br.central.app

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/** A lista de shows e viagens que a página mostra. Desce cifrada do GitHub e fica cifrada aqui: a chave só existe na página real, que não está neste repositório. */
object Eventos {
    private const val ESPERA = 3 * 3_600_000L
    private fun arquivo(c: Context) = File(c.filesDir, "eventos.json")
    fun ler(c: Context) = arquivo(c).takeIf { it.exists() }?.let { AtomicFile(it).readFully().decodeToString() }

    /** Ao abrir o app, no máximo a cada três horas. Sem internet, vale a última lista. */
    fun aoAbrir(c: Context, chegou: () -> Unit) {
        if (System.currentTimeMillis() - arquivo(c).lastModified() < ESPERA) return
        thread {
            try {
                val s = Gastos.baixar(BuildConfig.EVENTOS_URL).toString()
                AtomicFile(arquivo(c)).run { val o = startWrite(); try { o.write(s.toByteArray()); finishWrite(o) } catch (e: Exception) { failWrite(o); throw e } }
                chegou()
            } catch (e: Exception) { Log.w("Central", "eventos ${e.javaClass.simpleName}") }
        }
    }
}
