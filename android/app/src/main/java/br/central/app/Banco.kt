package br.central.app

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Os documentos da Central, um arquivo por documento, só neste aparelho e fora do backup do Google. */
object Banco {
    private lateinit var pasta: File
    private val docs = ConcurrentHashMap<String, String>()
    private val mexidos = ConcurrentHashMap.newKeySet<String>()
    private val NOME = Regex("[A-Za-z0-9_-]{1,80}")
    /** Estes quem escreve é o banco ou o relógio, nunca a pessoa: o retrato novo sempre vale. */
    private val ROBO = Regex("contas|inbox|saude_auto|investimentos_pluggy|tx_[0-9-]+")

    private const val FOTO = "l-fotos--"

    /** dados.json só existe no APK montado para a pessoa. Um retrato mais novo não passa por cima do que ela mudou aqui. */
    @Synchronized
    fun iniciar(c: Context) {
        pasta = File(c.noBackupFilesDir, "central").apply { mkdirs() }
        pasta.listFiles()?.filter { it.name.endsWith(".json") && !it.name.startsWith(FOTO) }?.forEach { f ->
            try { docs[f.name.removeSuffix(".json")] = String(AtomicFile(f).readFully()) } catch (e: java.io.IOException) { android.util.Log.w("Central", "doc ilegível: ${e.javaClass.simpleName}") }
        }
        val p = c.getSharedPreferences("banco", Context.MODE_PRIVATE)
        mexidos += p.getStringSet("mexidos", emptySet())!!
        if ("dados.json" !in (c.assets.list("") ?: emptyArray())) return
        val versao = c.assets.open("dados.versao").bufferedReader().use { it.readText().trim() }
        if (versao <= p.getString("retrato", "")!!) return
        val novo = JSONObject(c.assets.open("dados.json").bufferedReader().use { it.readText() })
        for (id in novo.keys()) if (id !in mexidos || ROBO.matches(id)) escrever(id, novo.getJSONObject(id).toString())
        p.edit().putString("retrato", versao).apply()
    }

    private fun escrever(id: String, json: String) {
        require(NOME.matches(id)) { "nome de documento" }
        val a = AtomicFile(File(pasta, "$id.json")); val o = a.startWrite()
        try { o.write(json.toByteArray()); a.finishWrite(o) } catch (e: Exception) { a.failWrite(o); throw e }
        if (!id.startsWith(FOTO)) docs[id] = json
    }

    private fun mexeu(c: Context, id: String) { if (!id.startsWith(FOTO) && mexidos.add(id)) c.getSharedPreferences("banco", Context.MODE_PRIVATE).edit().putStringSet("mexidos", mexidos.toSet()).apply() }

    @Synchronized
    fun gravar(c: Context, id: String, json: String) { escrever(id, JSONObject(json).toString()); mexeu(c, id) }

    @Synchronized
    fun apagar(c: Context, id: String) { require(NOME.matches(id)); File(pasta, "$id.json").delete(); docs.remove(id); mexeu(c, id) }

    /** Só as fotos ficam fora de [tudo]. */
    fun ler(id: String): JSONObject? { require(NOME.matches(id)); val f = File(pasta, "$id.json"); return if (f.exists()) JSONObject(String(AtomicFile(f).readFully())) else null }

    fun tudo(): String = docs.entries.joinToString(",", "{", "}") { JSONObject.quote(it.key) + ":" + it.value }
}
