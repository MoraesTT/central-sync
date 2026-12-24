package br.central.app

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** O que a página pode pedir ao celular. Os métodos rodam fora da linha da tela; o que mexe na tela passa por runOnUiThread. */
class Ponte(private val a: MainActivity) {
    /** Erro vira {"erro": tipo}: a mensagem pode citar dado pessoal e fica de fora. */
    private fun responde(f: () -> Any?): String = try { JSONObject().put("ok", f() ?: JSONObject.NULL).toString() } catch (e: Exception) { android.util.Log.w("Central", "ponte ${e.javaClass.simpleName}"); Diario.anotar("ponte: erro ${e.javaClass.simpleName}"); JSONObject().put("erro", e.javaClass.simpleName).toString() }

    // documentos
    @JavascriptInterface fun docs() = Banco.tudo()
    @JavascriptInterface fun grava(id: String, json: String) = responde { Banco.gravar(a, id, json); true }
    @JavascriptInterface fun apaga(id: String) = responde { Banco.apagar(a, id); true }

    // celular
    @JavascriptInterface fun estado(): String {
        val hoje = LocalDate.now(); val cfg = JSONObject(Json.gravar(Dados.config))
        val ids = Dados.config.itens.filter { it.meta }.map { it.id }
        return JSONObject().put("versao", BuildConfig.VERSION_NAME).put("barreira", BuildConfig.TEM_BARREIRA)
            .put("itens", cfg.getJSONArray("itens")).put("freio", cfg.getJSONObject("freio"))
            .put("uso", JSONObject().apply { Dados.config.freio.apps.forEach { put(it.pkg, Dados.uso(it.pkg)) } })
            .put("reels", Dados.conta("reels")).put("feitos", JSONObject().apply { ids.forEach { put(it, Dados.feitoEm(it, hoje) ?: return@forEach) } })
            .put("trancado", Dados.trancado()?.name ?: JSONObject.NULL).put("agenda", Calendario.pode(a))
            .put("pend", JSONArray(pendencias(a).map { JSONObject().put("id", it.id).put("nome", it.nome).put("porque", it.porque).put("ok", it.ok).put("confirmar", it.confirmar != null) }))
            .toString()
    }
    @JavascriptInterface fun liberar(id: String) = a.runOnUiThread { pendencias(a).firstOrNull { it.id == id }?.abrir?.invoke() }
    @JavascriptInterface fun confirmar(id: String) { pendencias(a).firstOrNull { it.id == id }?.confirmar?.let { Dados.confirmar(it) } }
    @JavascriptInterface fun ajustesDoApp() = a.runOnUiThread { abrir(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))) }
    @JavascriptInterface fun cores(topo: String, base: String) { val (t, b) = try { Color.parseColor(topo) to Color.parseColor(base) } catch (e: IllegalArgumentException) { return }; a.runOnUiThread { a.cores(t, b) } }
    @JavascriptInterface fun tela(ligada: Boolean) = a.runOnUiThread { a.telaLigada(ligada) }

    // alarmes e metas
    @JavascriptInterface fun salvaItem(json: String) = responde { val i = Json.lerItem(JSONObject(json)); require(i.titulo.isNotBlank()); Dados.mudar { c -> c.copy(itens = c.itens.filter { it.id != i.id } + i) }; true }
    @JavascriptInterface fun apagaItem(id: String) = responde { Dados.mudar { c -> c.copy(itens = c.itens.filter { it.id != id }) }; true }
    @JavascriptInterface fun feito(id: String, sim: Boolean) {
        if ((Dados.feitoEm(id, LocalDate.now()) != null) == sim) return
        Dados.marcar(id, sim)
        if (sim) { Agenda.cancelarExtra(a, id); a.getSystemService(NotificationManager::class.java).cancel(id, 1) }
    }
    @JavascriptInterface fun testar(alarme: Boolean) = if (alarme) Agenda.deNovo(a, Dados.TESTE.copy(alarme = true), 0, 0, 10) else Agenda.avisar(a, Dados.TESTE, 0)

    // freio
    @JavascriptInterface fun freio(json: String) = responde { val f = Json.lerFreio(JSONObject(json)); Dados.mudar { it.copy(freio = f) }; a.runOnUiThread { FreioService.ajustar(a) }; true }
    /** Entrega e esquece: a página guarda no registro dela. */
    @JavascriptInterface fun pausas(): String = Dados.levarPausas()

    // relatório
    @JavascriptInterface fun relatorio(): String = Relatorio.texto(a)
    @JavascriptInterface fun copia(texto: String) = a.runOnUiThread { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Central", texto)) }
    @JavascriptInterface fun manda(texto: String) = a.runOnUiThread { abrir(a, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto), null)) }

    // agenda do celular
    @JavascriptInterface fun agenda(de: String, ate: String) = responde { Calendario.eventos(a, de, ate) }
    @JavascriptInterface fun agendaCria(json: String) = responde { Calendario.criar(a, JSONObject(json)) }
    @JavascriptInterface fun agendaAvisos(id: String, json: String) = responde { Calendario.mudarAvisos(a, id, JSONArray(json)); true }
    @JavascriptInterface fun agendaApaga(id: String) = responde { Calendario.apagar(a, id); true }

    /** Guarda um arquivo na pasta Downloads. */
    @JavascriptInterface fun salva(nome: String, tipo: String, b64: String) = responde {
        check(Build.VERSION.SDK_INT >= 29) { "Android antigo" }
        val r = a.contentResolver
        val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, nome.replace(Regex("[^\\w. -]"), "_")); put(MediaStore.Downloads.MIME_TYPE, tipo) }
        val u = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("não criou")
        r.openOutputStream(u)!!.use { it.write(Base64.decode(b64, Base64.DEFAULT)) }; true
    }
}
