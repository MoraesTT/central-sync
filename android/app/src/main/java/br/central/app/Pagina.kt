package br.central.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Locale

/** O que as duas telas de página (a principal e a do alarme) têm em comum. */
object Pagina {
    const val CASA = "central.invalid"
    const val INICIO = "https://$CASA/"
    private val TIPOS = mapOf("html" to "text/html", "js" to "text/javascript", "css" to "text/css", "woff2" to "font/woff2")

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    fun nova(c: Context) = WebView(c).apply {
        setBackgroundColor(c.getColor(R.color.fundo)); overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false
        settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false; allowContentAccess = false; mediaPlaybackRequiresUserGesture = false; textZoom = 100; setSupportMultipleWindows(false) }
    }

    /** A página desenha atrás do relógio: recebe em `centralMargens(topo, base)` quanto deixar livre. Com o teclado aberto, ela encolhe. */
    fun margens(web: WebView, aoMudar: (Int, Int) -> Unit) {
        ViewCompat.setOnApplyWindowInsetsListener(web) { v, i ->
            val s = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()); val tec = i.getInsets(WindowInsetsCompat.Type.ime()).bottom
            (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { it.setMargins(s.left, 0, s.right, tec); v.layoutParams = it }
            val d = v.resources.displayMetrics.density
            aoMudar(Math.round(s.top / d), if (tec > 0) 0 else Math.round(s.bottom / d))
            WindowInsetsCompat.CONSUMED
        }
    }

    fun podeCamera(c: Context) = c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    fun soCamera(r: PermissionRequest) = r.origin.host == CASA && r.resources.contentEquals(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))

    /** Só os arquivos do próprio app abrem aqui dentro. A internet fica de fora: a ponte dá acesso aos dados. */
    open class Cliente(private val a: Activity, private val aoCair: () -> Unit) : WebViewClient() {
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
            val nada = { WebResourceResponse("text/plain", "utf-8", 404, "Nada", emptyMap(), "".byteInputStream()) }
            val u = r.url
            if (u.host != CASA || u.scheme != "https") return nada()
            val nome = u.path.orEmpty().trim('/').ifEmpty { "index.html" }
            val tipo = TIPOS[nome.substringAfterLast('.').lowercase(Locale.ROOT)] ?: return nada()
            return try { WebResourceResponse(tipo, "utf-8", a.assets.open("web/$nome")) } catch (e: java.io.IOException) { nada() }
        }

        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            if (r.url.host == CASA) return false
            if (r.hasGesture() && r.url.scheme == "https") abrir(a, Intent(Intent.ACTION_VIEW, r.url))
            return true
        }

        override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, e: WebResourceResponse) { if (r.isForMainFrame) semPagina() }
        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) semPagina() }
        open fun semPagina() {}

        /** O Android pode derrubar o processo da página com a memória cheia: recomeça em vez de fechar o app. */
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { Diario.anotar("página: o sistema derrubou"); aoCair(); return true }
    }
}
