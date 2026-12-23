package br.central.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

private fun quando(i: Instant): String {
    val t = i.atZone(ZoneId.systemDefault()); val h = t.format(DateTimeFormatter.ofPattern("HH:mm"))
    return when (t.toLocalDate()) { LocalDate.now() -> "hoje às $h"; LocalDate.now().minusDays(1) -> "ontem às $h"; else -> t.format(DateTimeFormatter.ofPattern("dd/MM")) + " às $h" }
}

@Composable
fun CartaoGastos() {
    val c = LocalContext.current.applicationContext; val r = Gastos.resumo
    Cartao(if (r == null) "Gastos do mês" else "Gastos de ${r.mes}") {
        if (r != null) {
            Text(if (r.estourou) "Acima do limite" else "Livre para gastar", color = Cinza)
            Text(r.livre, fontFamily = Fell, fontSize = 38.sp, color = if (r.estourou) Vermelho else Osso)
            LinearProgressIndicator({ r.parte }, Modifier.fillMaxWidth().padding(vertical = 8.dp), color = if (r.parte >= 1f) Vermelho else if (r.parte >= .7f) Ambar else Verde, trackColor = Linha, drawStopIndicator = {})
            Text("Gastou ${r.gasto} de ${r.limite}." + if (r.porDia.isNotEmpty()) " Dá ${r.porDia} por dia." else "", color = Cinza)
            Spacer(Modifier.height(10.dp))
            r.ultimas.forEach { g -> Row(Modifier.padding(vertical = 3.dp)) { Text(g.dia, Modifier.width(56.dp), color = Cinza); Text(g.nome, Modifier.weight(1f), maxLines = 1); Text(g.valor) } }
        }
        Gastos.erro?.let { Text(it, Modifier.padding(top = 8.dp), color = Ambar) }
        r?.dadosDe?.let { Text("Dados do banco lidos ${quando(it)}.", Modifier.padding(top = 8.dp), fontSize = 14.sp, color = Cinza) }
        TextButton({ thread { Gastos.atualizar(c, true) } }, enabled = !Gastos.ocupado) { Text(if (Gastos.ocupado) "Atualizando" else "Atualizar agora") }
    }
}

/** Já abre na pasta Downloads, onde a Central deixa o arquivo. */
private class DoDownloads : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>) =
        super.createIntent(context, input).putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload"))
}

@Composable
fun LigarGastos() {
    val c = LocalContext.current
    var codigo by remember { mutableStateOf("") }
    var aviso by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val escolher = rememberLauncherForActivityResult(DoDownloads()) { uri -> if (uri != null) Gastos.importar(c, uri, codigo) { ok, t -> aviso = ok to t; if (ok) codigo = "" } }
    Cartao("Gastos do Open Finance") {
        if (Gastos.ligado) {
            Text("Ligado. Os gastos chegam sozinhos, mesmo com o app fechado.", color = Verde)
            TextButton({ Gastos.desligar(c.applicationContext); aviso = null }) { Text("Desligar e apagar os gastos deste celular", color = Vermelho) }
        } else {
            Text("Na Central, abra Financeiro, Contas, e toque em \"Ligar no celular\". Ela baixa um arquivo e mostra um código.", color = Cinza)
            OutlinedTextField(codigo, { codigo = it }, Modifier.fillMaxWidth().padding(vertical = 10.dp), label = { Text("Código") }, singleLine = true)
            Botao(if (Gastos.ocupado) "Abrindo" else "Escolher o arquivo", Modifier.fillMaxWidth(), ativo = !Gastos.ocupado && Cifra.limpar(codigo).length == 16) { escolher.launch(arrayOf("*/*")) }
        }
        aviso?.let { (ok, t) -> Text(t, Modifier.padding(top = 8.dp), color = if (ok) Verde else Ambar) }
    }
}
