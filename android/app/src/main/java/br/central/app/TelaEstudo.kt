package br.central.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private fun tempo(min: Int) = if (min < 60) "$min min" else "${min / 60} h" + if (min % 60 > 0) " ${min % 60}" else ""

@Composable
private fun relogio(): Long { var t by remember { mutableLongStateOf(System.currentTimeMillis()) }; LaunchedEffect(Unit) { while (true) { delay(1000); t = System.currentTimeMillis() } }; return t }

@Composable
private fun Barra(parte: Float, cor: androidx.compose.ui.graphics.Color) = LinearProgressIndicator({ parte.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 8.dp), color = cor, trackColor = Linha, drawStopIndicator = {})

/** Na tela Hoje. */
@Composable
fun CartaoEstudo(abrir: () -> Unit) {
    val e = Dados.config.estudo; val hoje = LocalDate.now(); val min = Estudos.minutosHoje(); relogio()
    Cartao("Estudo") {
        Text("${tempo(min)} de ${tempo(e.metaMin)}", fontSize = 26.sp, fontWeight = FontWeight.Light)
        Barra(min / e.metaMin.toFloat(), if (min >= e.metaMin) Verde else Ambar)
        val b = Estudos.bloco
        if (b == null) e.prova?.let { p -> Contas.sugerir(p, Estudos.sessoes, hoje)?.let { Text("Agora: ${it.materia.nome}", color = Cinza) } }
        val rev = Estudos.revisoes.count { it.para <= hoje }
        if (rev > 0) Text(if (rev == 1) "1 erro para revisar." else "$rev erros para revisar.", color = Cinza)
        Spacer(Modifier.height(12.dp))
        Botao(if (b == null) "Estudar" else if (b.acabou()) "Registrar o bloco" else "Ver o bloco", Modifier.fillMaxWidth()) { abrir() }
    }
}

@Composable
fun TelaEstudo() {
    val e = Dados.config.estudo; val hoje = LocalDate.now(); val s = Estudos.sessoes; val agora = relogio()
    val b = Estudos.bloco
    if (b != null && !b.acabou(agora)) { EmBloco(b, agora); return }
    if (b != null) { Registrar(b); return }

    Titulo("Estudo")
    val p = e.prova
    if (p == null) { Cartao { Text("Nenhum concurso cadastrado.", color = Cinza) }; return }
    Comecar(p, s, hoje)
    Revisar(hoje)
    Semana(e, s, hoje)
    CartaoProva(e, p, s, hoje)
}

@Composable
private fun EmBloco(b: Bloco, agora: Long) {
    val falta = ((b.fim - agora) / 1000).coerceAtLeast(0)
    var certeza by remember { mutableStateOf(false) }
    Titulo(b.materia)
    Text("%d:%02d".format(falta / 60, falta % 60), Modifier.padding(top = 40.dp, bottom = 12.dp), fontSize = 88.sp, fontWeight = FontWeight.Light)
    Barra(1 - falta / (b.min * 60f), Verde)
    Text("Instagram e TikTok trancados até o fim. Pode bloquear a tela, a contagem continua.", Modifier.padding(top = 12.dp, bottom = 40.dp), color = Cinza)
    if (certeza) {
        Text("Contam só os minutos que passaram.", Modifier.padding(bottom = 10.dp), color = Cinza)
        Botao("Continuar estudando", Modifier.fillMaxWidth()) { certeza = false }
        Spacer(Modifier.height(10.dp))
        Botao("Parar mesmo", Modifier.fillMaxWidth(), cheio = false) { Estudos.parar() }
    } else Botao("Parar antes", Modifier.fillMaxWidth(), cheio = false) { certeza = true }
}

@Composable
private fun Registrar(b: Bloco) {
    var feitas by remember { mutableStateOf("") }; var certas by remember { mutableStateOf("") }; var erros by remember { mutableStateOf("") }
    val f = feitas.toIntOrNull() ?: 0; val c = certas.toIntOrNull() ?: 0
    Titulo("Bloco feito")
    Cartao(b.materia) {
        Text("${tempo(b.min)} de estudo.", color = Cinza)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val num = KeyboardOptions(keyboardType = KeyboardType.Number)
            OutlinedTextField(feitas, { feitas = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), label = { Text("Questões") }, singleLine = true, keyboardOptions = num)
            OutlinedTextField(certas, { certas = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), label = { Text("Acertos") }, singleLine = true, keyboardOptions = num, isError = c > f)
        }
        OutlinedTextField(erros, { erros = it }, Modifier.fillMaxWidth().padding(top = 10.dp), label = { Text("O que você errou") }, minLines = 3)
        Text("Um erro por linha, escrito como a regra certa. Cada um volta em 1, 7 e 30 dias.", Modifier.padding(top = 6.dp, bottom = 14.dp), fontSize = 14.sp, color = Cinza)
        if (c > f) Text("Os acertos passaram do número de questões.", Modifier.padding(bottom = 10.dp), color = Vermelho)
        Botao("Salvar", Modifier.fillMaxWidth(), ativo = c <= f) { Estudos.registrar(f, c, erros) }
    }
}

@Composable
private fun Comecar(p: Prova, s: List<Sessao>, hoje: LocalDate) {
    val sug = remember(p, s, hoje) { Contas.sugerir(p, s, hoje) } ?: return
    var materia by remember(sug) { mutableStateOf(sug.materia.nome) }
    var min by remember { mutableIntStateOf(50) }
    var lista by remember { mutableStateOf(false) }
    Cartao("Próximo bloco") {
        Text(materia, fontSize = 22.sp, lineHeight = 28.sp)
        if (materia == sug.materia.nome) Text(sug.porque, Modifier.padding(top = 4.dp), color = Cinza)
        Box {
            TextButton({ lista = true }) { Text("Trocar matéria") }
            DropdownMenu(lista, { lista = false }) { p.materias.forEach { m -> DropdownMenuItem({ Text(m.nome) }, { materia = m.nome; lista = false }) } }
        }
        Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(25, 50, 90, 120).forEach { n -> FilterChip(min == n, { min = n }, { Text("$n min") }) } }
        Botao("Começar", Modifier.fillMaxWidth()) { Estudos.comecar(materia, min) }
    }
}

@Composable
private fun Revisar(hoje: LocalDate) {
    val fila = Estudos.revisoes.filter { it.para <= hoje }.sortedBy { it.para }
    val r = fila.firstOrNull() ?: return
    var ver by remember(r.id, r.etapa) { mutableStateOf(false) }
    Cartao(if (fila.size == 1) "1 erro para revisar" else "${fila.size} erros para revisar") {
        Text(r.materia, color = Cinza)
        if (!ver) { Text("Lembra da regra que você errou aqui?", Modifier.padding(vertical = 10.dp), fontSize = 18.sp); Botao("Mostrar", Modifier.fillMaxWidth(), cheio = false) { ver = true } }
        else {
            Text(r.texto, Modifier.padding(vertical = 10.dp), fontSize = 18.sp, lineHeight = 25.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Botao("Não lembrei", Modifier.weight(1f), cheio = false) { Estudos.revisar(r, false) }
                Botao("Lembrei", Modifier.weight(1f)) { Estudos.revisar(r, true) }
            }
        }
    }
}

@Composable
private fun Semana(e: Estudo, s: List<Sessao>, hoje: LocalDate) {
    val seg = hoje.minusDays(hoje.dayOfWeek.value - 1L)
    val dias = (0..6L).map { seg.plusDays(it) }; val mins = dias.map { Contas.minutos(s, it) }
    val teto = maxOf(e.metaMin, mins.max())
    val seq = Contas.sequencia(s, hoje, 25)
    Cartao("Semana") {
        Text("${tempo(mins.sum())} de ${tempo(e.metaMin * 7)}" + if (seq > 1) ", $seq dias seguidos" else "", color = Cinza)
        Row(Modifier.fillMaxWidth().height(120.dp).padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            dias.forEachIndexed { k, d ->
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                        Box(Modifier.fillMaxWidth().fillMaxHeight(maxOf(0.02f, mins[k] / teto.toFloat())).background(if (mins[k] >= e.metaMin) Verde else if (mins[k] > 0) Ambar else Linha))
                    }
                    Text(NOMES[k], fontSize = 13.sp, color = if (d == hoje) Osso else Cinza)
                }
            }
        }
        Passo("Meta por dia", e.metaMin, 30, 30..480, "min") { v -> Dados.mudar { it.copy(estudo = it.estudo.copy(metaMin = v)) } }
    }
}

@Composable
private fun CartaoProva(e: Estudo, p: Prova, s: List<Sessao>, hoje: LocalDate) {
    if (e.provas.size > 1) Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        e.provas.forEachIndexed { k, x -> FilterChip(k == e.atual, { Dados.mudar { it.copy(estudo = it.estudo.copy(atual = k)) } }, { Text(x.nome) }) }
    }
    Cartao(p.nome) {
        Text(p.data?.let { val d = ChronoUnit.DAYS.between(hoje, it); if (d >= 0) "Faltam $d dias." else "A prova já passou." } ?: p.quando, color = Cinza)
        val total = p.materias.sumOf { it.questoes }; val nota = Contas.nota(p, s); val alvo = Math.ceil(total * p.alvo / 100.0).toInt()
        if (nota != null) { Text("Hoje você faria ${Math.round(nota)} de $total", Modifier.padding(top = 10.dp), fontSize = 20.sp, color = if (nota >= alvo) Verde else Ambar) }
        Text("Meta: $alvo de $total (${p.alvo}%)." + if (nota == null) " A nota estimada aparece com ${Contas.MINIMO} questões feitas em cada matéria." else "", Modifier.padding(top = 4.dp), color = Cinza)
        if (p.nota.isNotEmpty()) Text(p.nota, Modifier.padding(top = 6.dp), fontSize = 14.sp, color = Cinza)
        Spacer(Modifier.height(8.dp))
        p.materias.sortedByDescending { it.questoes }.forEach { m ->
            val (a, n) = Contas.acerto(s, m.nome); val pct = Math.round(a * 100).toInt()
            Column(Modifier.padding(top = 10.dp)) {
                Row { Text(m.nome, Modifier.weight(1f)); Text(if (n > 0) "$pct%" else "sem dados", color = if (n == 0) Cinza else if (pct >= p.alvo) Verde else Ambar) }
                Text("${m.questoes} na prova" + if (n > 0) ", $n feitas" else "", fontSize = 14.sp, color = Cinza)
            }
        }
    }
}
