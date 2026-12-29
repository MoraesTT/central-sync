package br.central.app

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.VolumeShaper
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** Toques do alarme: os prontos vêm na pasta da página; as músicas do celular são copiadas para cá, para tocar mesmo se a pessoa apagar a original. */
object Sons {
    private const val MAX = 60L * 1024 * 1024
    private var prova: MediaPlayer? = null

    private fun pasta(c: Context) = File(c.filesDir, "sons").apply { mkdirs() }

    /** null = não existe; quem chama toca o toque de reserva. */
    fun arquivo(c: Context, id: String): File? {
        if (!id.matches(Regex("[\\w-]{1,60}\\.\\w{1,5}"))) return null
        val f = File(pasta(c), id)
        if (f.length() > 0) return f
        return try { c.assets.open("web/$id").use { e -> f.outputStream().use { e.copyTo(it) } }; f } catch (e: java.io.IOException) { f.delete(); null }
    }

    /** Copia a música escolhida e confere se o celular consegue tocar. Devolve o id e o nome. Roda fora da linha da tela. */
    fun importar(c: Context, u: Uri): Pair<String, String> {
        var nome = "Música"; var tam = 0L
        c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) { nome = it.getString(0) ?: nome; tam = it.getLong(1) } }
        require(tam <= MAX) { "grande" }
        val f = File(pasta(c), "m${System.currentTimeMillis()}.som")
        try {
            c.contentResolver.openInputStream(u)!!.use { e -> f.outputStream().use { e.copyTo(it) } }
            MediaPlayer().run { try { setDataSource(f.path); prepare(); require(duration > 0) } finally { release() } }
        } catch (e: Exception) { f.delete(); throw e }
        return f.name to nome.substringBeforeLast('.').take(60)
    }
    fun apagar(c: Context, id: String) { if (id.matches(Regex("m\\d+\\.som"))) File(pasta(c), id).delete() }

    /** [sobe]: a mesma subida do alarme, para o teste soar como a hora de verdade. */
    @Synchronized fun provar(c: Context, id: String, sobe: Int): Boolean {
        parar(); val f = arquivo(c, id) ?: return false
        prova = MediaPlayer().apply { setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()); setDataSource(f.path); isLooping = true; prepare()
            if (sobe > 0) createVolumeShaper(VolumeShaper.Configuration.Builder().setDuration(sobe * 1000L).setCurve(FloatArray(16) { it / 15f }, FloatArray(16) { Regras.ganho(it * sobe * 1000L / 15, sobe) }).build()).apply(VolumeShaper.Operation.PLAY)
            start() }
        return true
    }
    @Synchronized fun parar() { prova?.release(); prova = null }
}
