package br.central.app

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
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
    @JavascriptInterface fun le(id: String) = responde { Banco.ler(id) }
    @JavascriptInterface fun grava(id: String, json: String) = responde { Banco.gravar(a, id, json); true }
    @JavascriptInterface fun apaga(id: String) = responde { Banco.apagar(a, id); true }

    // celular
    @JavascriptInterface fun estado(): String {
        val hoje = LocalDate.now(); val cfg = JSONObject(Json.gravar(Dados.config))
        val ids = Dados.config.itens.filter { it.meta }.map { it.chave }.distinct()
        return JSONObject().put("versao", BuildConfig.VERSION_NAME).put("barreira", BuildConfig.TEM_BARREIRA)
            .put("itens", cfg.getJSONArray("itens")).put("freio", cfg.getJSONObject("freio"))
            .put("uso", JSONObject().apply { Dados.config.freio.apps.forEach { put(it.pkg, Dados.uso(it.pkg)) } })
            .put("reels", Dados.conta("reels")).put("feitos", JSONObject().apply { ids.forEach { put(it, Dados.feitoEm(it, hoje) ?: return@forEach) } })
            .put("tempo", Dados.corrida?.takeIf { it.fim > System.currentTimeMillis() }?.let(Tempo::gravar) ?: JSONObject.NULL).put("terminados", JSONArray(Dados.terminados())).put("calados", JSONArray(Dados.calados()))
            .put("trancado", Dados.trancado()?.name ?: JSONObject.NULL).put("agenda", Calendario.pode(a))
            .put("pend", JSONArray(pendencias(a).map { JSONObject().put("id", it.id).put("nome", it.nome).put("porque", it.porque).put("ok", it.ok).put("confirmar", it.confirmar != null) }))
            .toString()
    }
    @JavascriptInterface fun liberar(id: String) = a.runOnUiThread { pendencias(a).firstOrNull { it.id == id }?.abrir?.invoke() }
    @JavascriptInterface fun confirmar(id: String) { pendencias(a).firstOrNull { it.id == id }?.confirmar?.let { Dados.confirmar(it) } }
    @JavascriptInterface fun ajustesDoApp() = a.runOnUiThread { abrir(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))) }
    @JavascriptInterface fun barra(claro: Boolean, baseClara: Boolean) = a.runOnUiThread { a.barra(claro, baseClara) }
    @JavascriptInterface fun margens() = a.margens.let { "{\"t\":${it.first},\"b\":${it.second}}" }
    @JavascriptInterface fun tela(ligada: Boolean) = a.runOnUiThread { a.telaLigada(ligada) }

    // alarmes e metas
    /** A lista inteira de uma vez: quem manda nos alarmes é a página. */
    @JavascriptInterface fun itens(json: String) = responde {
        val l = JSONArray(json); val novos = (0 until l.length()).map { Json.lerItem(l.getJSONObject(it)) }
        if (novos != Dados.config.itens) Dados.mudar { it.copy(itens = novos) }; true
    }
    @JavascriptInterface fun salvaItem(json: String) = responde { val i = Json.lerItem(JSONObject(json)); require(i.titulo.isNotBlank()); Dados.mudar { c -> c.copy(itens = c.itens.filter { it.id != i.id } + i) }; true }
    @JavascriptInterface fun apagaItem(id: String) = responde { Dados.mudar { c -> c.copy(itens = c.itens.filter { it.id != id }) }; true }
    @JavascriptInterface fun feito(id: String, sim: Boolean) {
        if ((Dados.feitoEm(id, LocalDate.now()) != null) == sim) return
        Dados.marcar(id, sim)
        if (sim) Agenda.resolver(a, id)
    }
    @JavascriptInterface fun antes() = responde { Dados.antes(7) }
    @JavascriptInterface fun testar(alarme: Boolean) = if (alarme) Agenda.deNovo(a, Dados.TESTE.copy(alarme = true), 0, 0, 10) else Agenda.avisar(a, Dados.TESTE, 0)

    /** Mostra agora um aviso da lista, para a pessoa ver como ele chega. */
    @JavascriptInterface fun mostra(id: String) { Dados.item(id)?.let { Agenda.avisar(a, it, 0) } }

    // toques
    @JavascriptInterface fun escolheSom() = a.runOnUiThread { a.escolherSom() }
    @JavascriptInterface fun apagaSom(id: String) = Sons.apagar(a, id)
    @JavascriptInterface fun provaSom(id: String, sobe: Int) = responde { Sons.provar(a, id, sobe) }
    @JavascriptInterface fun paraSom() = Sons.parar()

    // tempo correndo
    @JavascriptInterface fun tempo(titulo: String, min: Int, id: String) = a.runOnUiThread { Tempo.comecar(a, Tempo.ESTUDO, titulo.take(60), min, id) }
    @JavascriptInterface fun paraTempo() = a.runOnUiThread { Tempo.parar(a) }

    // freio
    /** [depois]: regras mais frouxas que só valem daqui a 12 horas, cada uma com sua hora. */
    @JavascriptInterface fun freio(json: String, depois: String) = responde { val f = Json.lerFreio(JSONObject(json)); val d = Json.lerDepois(JSONArray(depois)); Dados.mudar { it.copy(freio = f, depois = d) }; a.runOnUiThread { FreioService.ajustar(a) }; true }
    /** O aviso fixo que o Android exige do Freio ainda aparece? Só a pessoa pode apagá-lo, na chave que [escondeAviso] abre; o serviço segue de pé sem ele. */
    @JavascriptInterface fun avisoFixo() = a.getSystemService(NotificationManager::class.java).getNotificationChannel(Agenda.FREIO)?.importance != NotificationManager.IMPORTANCE_NONE
    @JavascriptInterface fun escondeAviso() = a.runOnUiThread { abrir(a, Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, Agenda.FREIO)) }
    /** Mostra a tela que tira do app, sem contar. */
    @JavascriptInterface fun mostraChega() = a.runOnUiThread { a.startActivity(Intent(a, ChegaActivity::class.java).putExtra("prova", true)) }
    /** Entrega e esquece: a página guarda no registro dela. */
    @JavascriptInterface fun pausas(): String = Dados.levarPausas()

    /** Os apps que aparecem na gaveta do celular, menos este. */
    @JavascriptInterface fun apps() = responde {
        val pm = a.packageManager
        val l = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        JSONArray(l.distinctBy { it.first }.filter { it.first != a.packageName }.sortedBy { it.second.lowercase() }.map { JSONObject().put("pkg", it.first).put("nome", it.second) })
    }

    // banco ao vivo
    @JavascriptInterface fun ligaBanco(codigo: String) = a.runOnUiThread { a.ligarBanco(codigo.trim()) }
    /** null = ainda não ligado. */
    @JavascriptInterface fun banco() = responde { Gastos.docs(a) }

    @JavascriptInterface fun eventos() = Eventos.ler(a).orEmpty()

    // relatório
    @JavascriptInterface fun relatorio(): String = Relatorio.texto(a)
    @JavascriptInterface fun copia(texto: String) = a.runOnUiThread { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Prumo", texto)) }
    @JavascriptInterface fun manda(texto: String) = a.runOnUiThread { abrir(a, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto), null)) }

    // agenda do celular
    @JavascriptInterface fun agenda(de: String, ate: String) = responde { Calendario.eventos(a, de, ate) }
    @JavascriptInterface fun agendaCria(json: String) = responde { Calendario.criar(a, JSONObject(json)) }
    @JavascriptInterface fun agendaAvisos(id: String, json: String) = responde { Calendario.mudarAvisos(a, id, JSONArray(json)); true }
    @JavascriptInterface fun agendaMuda(id: String, json: String) = responde { Calendario.mudar(a, id, JSONObject(json)); true }
    /** O que a pessoa marcou no dia, para o Claude ler. */
    @JavascriptInterface fun temRegistro() = responde { Calendario.temRegistro(a) }
    @JavascriptInterface fun registra(dia: String, texto: String) = responde { Calendario.registrar(a, dia, texto); true }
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
