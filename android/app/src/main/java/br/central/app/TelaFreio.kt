package br.central.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.LocalTime

@Composable
fun TelaFreio(volta: Int, ajustes: () -> Unit) {
    val c = LocalContext.current
    Dados.versao
    var agora by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); agora = LocalDateTime.now() } }
    val f = Dados.config.freio
    val motivo = remember(agora, f, Dados.versao) { Dados.trancado() }
    val aberto = motivo == null || Dados.destrancado()
    fun mudar(g: (Freio) -> Freio) { Dados.mudar { it.copy(freio = g(it.freio)) }; FreioService.ajustar(c) }
    var editando by remember { mutableStateOf<Int?>(null) }

    Titulo("Freio")
    if (!remember(volta) { Permissoes.freio(c) }) Cartao { Text("O freio ainda não funciona: faltam permissões.", color = Ambar); Spacer(Modifier.height(10.dp)); Botao("Liberar") { ajustes() } }
    if (motivo != null) Cartao("Trancado agora") {
        Text(when (motivo) {
            Motivo.HORARIO -> "Abre às ${Regras.fimDaJanela(f, agora)?.toLocalTime()}."
            Motivo.ESTUDANDO -> "Abre quando o bloco de estudo terminar."
            Motivo.ANTES -> "Abre com ${f.antesMin} min de estudo. Você fez ${Estudos.minutosHoje()}."
            else -> "O limite de hoje acabou. Abre amanhã."
        }, color = Cinza)
        Spacer(Modifier.height(10.dp))
        val falta = Dados.faltaDestrancar()
        when {
            aberto -> Text("Você pode mexer nas regras por ${Regras.DESTRANCA_DURA} min.", color = Ambar)
            Dados.pedidoEm > 0 && falta > 0 -> Text("As regras abrem em ${falta / 60_000}:${"%02d".format(falta / 1000 % 60)}. Volte aqui se ainda quiser.", color = Ambar)
            else -> { Text("As regras também estão trancadas.", fontSize = 14.sp, color = Cinza); TextButton({ Dados.pedirDestranca() }) { Text("Pedir para mexer daqui a ${Regras.DESTRANCA_ESPERA} min") } }
        }
    }
    Cartao("Hoje") { ResumoFreio(f) }
    Cartao("Horários trancados") {
        f.janelas.forEachIndexed { k, j ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable(aberto) { editando = k }.padding(vertical = 8.dp)) { Text("${j.de} às ${j.ate}", fontSize = 20.sp); Text("${j.nome}, ${dias(j.dias)}", fontSize = 14.sp, color = Cinza) }
                Switch(j.ativo, { v -> mudar { x -> x.copy(janelas = x.janelas.mapIndexed { n, y -> if (n == k) y.copy(ativo = v) else y }) } }, enabled = aberto)
            }
        }
        // Apertar pode sempre.
        TextButton({ mudar { it.copy(janelas = it.janelas + Janela("Novo horário", LocalTime.of(12, 0), LocalTime.of(13, 0), ativo = false)) }; editando = f.janelas.size }) { Text("Adicionar horário") }
    }
    Cartao("Regras") {
        Chave("Freio ligado", "Vale para os apps da lista abaixo.", f.ligado, aberto || !f.ligado) { v -> mudar { it.copy(ligado = v) } }
        Chave("Estudar antes de abrir", if (f.antesMin > 0) "Só abre depois de estudar no dia." else "Desligado.", f.antesMin > 0, aberto || f.antesMin == 0) { v -> mudar { it.copy(antesMin = if (v) 60 else 0) } }
        if (f.antesMin > 0) Passo("Estudo para abrir", f.antesMin, 10, 10..240, "min", aberto) { v -> mudar { it.copy(antesMin = v) } }
        if (BuildConfig.TEM_BARREIRA) Chave("Barrar o Reels e o Shorts", "Sai do vídeo curto sozinho e deixa o resto do app.", f.barrarReels, aberto || !f.barrarReels) { v -> mudar { it.copy(barrarReels = v) } }
        Passo("Pausa antes de abrir", f.espera, 5, 5..60, "s", aberto) { v -> mudar { it.copy(espera = v) } }
        Passo("Tempo por abertura", f.sessao, 5, 5..30, "min", aberto) { v -> mudar { it.copy(sessao = v) } }
    }
    Cartao("Apps e limite por dia") {
        f.apps.forEach { a ->
            Chave(a.nome, null, a.ativo, aberto || !a.ativo) { v -> mudar { x -> x.copy(apps = x.apps.map { if (it.pkg == a.pkg) it.copy(ativo = v) else it }) } }
            if (a.ativo) Passo("Limite", a.limite, 5, 5..180, "min", aberto) { v -> mudar { x -> x.copy(apps = x.apps.map { if (it.pkg == a.pkg) it.copy(limite = v) else it }) } }
        }
    }
    editando?.let { k -> f.janelas.getOrNull(k)?.let { j -> EditorJanela(j, { editando = null }, { mudar { x -> x.copy(janelas = x.janelas.filterIndexed { n, _ -> n != k }) }; editando = null }) { nova -> mudar { x -> x.copy(janelas = x.janelas.mapIndexed { n, y -> if (n == k) nova else y }) }; editando = null } } }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditorJanela(j: Janela, fechar: () -> Unit, apagar: () -> Unit, salvar: (Janela) -> Unit) {
    var nome by remember { mutableStateOf(j.nome) }
    var d by remember { mutableStateOf(j.dias) }
    val de = rememberTimePickerState(j.de.hour, j.de.minute, true)
    val ate = rememberTimePickerState(j.ate.hour, j.ate.minute, true)
    ModalBottomSheet(fechar, sheetState = rememberModalBottomSheetState(true), containerColor = Painel) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text("Tranca às", color = Cinza); TimeInput(de, Modifier.align(Alignment.CenterHorizontally))
            Text("Abre às", color = Cinza); TimeInput(ate, Modifier.align(Alignment.CenterHorizontally))
            OutlinedTextField(nome, { nome = it }, Modifier.fillMaxWidth(), label = { Text("Nome") }, singleLine = true)
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { NOMES.forEachIndexed { k, n -> FilterChip(k + 1 in d, { d = if (k + 1 in d) d - (k + 1) else d + (k + 1) }, { Text(n) }) } }
            Text("Nenhum dia marcado vale todo dia.", fontSize = 14.sp, color = Cinza)
            Spacer(Modifier.height(12.dp))
            val a = LocalTime.of(de.hour, de.minute); val b = LocalTime.of(ate.hour, ate.minute)
            Botao("Salvar", Modifier.fillMaxWidth(), ativo = a != b) { salvar(Janela(nome.trim().ifEmpty { "Horário" }, a, b, if (d.size == 7) emptySet() else d, true)) }
            TextButton(apagar, Modifier.fillMaxWidth()) { Text("Apagar", color = Vermelho) }
        }
    }
}
