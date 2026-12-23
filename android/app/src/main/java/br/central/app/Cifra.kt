package br.central.app

import org.json.JSONObject
import java.security.KeyFactory
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/** Os dois formatos que chegam de fora: a busca do GitHub e o arquivo que a Central gera para ligar o celular. */
object Cifra {
    private fun b64(s: String): ByteArray = Base64.getDecoder().decode(s)

    private fun gcm(chave: ByteArray, iv: ByteArray, dados: ByteArray): String =
        Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(chave, "AES"), GCMParameterSpec(128, iv)); String(doFinal(dados)) }

    /** Mesmo formato do decifra.mjs: chave AES embrulhada com RSA-OAEP (SHA-256) e conteúdo em AES-256-GCM. */
    fun busca(e: JSONObject, pem: String): String {
        val der = b64(pem.replace(Regex("-----[^-]+-----"), "").replace(Regex("\\s+"), ""))
        val rsa = Cipher.getInstance("RSA/ECB/OAEPPadding")
        rsa.init(Cipher.DECRYPT_MODE, KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der)), OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT))
        return gcm(rsa.doFinal(b64(e.getString("k"))), b64(e.getString("iv")), b64(e.getString("data")) + b64(e.getString("tag")))
    }

    /** O código vem com ou sem traços e espaços, em qualquer caixa. */
    fun limpar(codigo: String) = codigo.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    fun pacote(texto: String, codigo: String): JSONObject {
        val e = JSONObject(texto)
        require(e.optString("tipo") == "central-celular") { "outro arquivo" }
        val chave = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(limpar(codigo).toCharArray(), b64(e.getString("sal")), e.getInt("voltas").coerceIn(1, 2_000_000), 256)).encoded
        return JSONObject(gcm(chave, b64(e.getString("iv")), b64(e.getString("dados"))))
    }
}
