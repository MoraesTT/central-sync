package br.central.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {
    /** Sobe a cada volta para o app: as permissões são reconferidas. */
    private var volta by mutableIntStateOf(0)

    private var aba by mutableStateOf(Aba.HOJE)

    private fun lerAba(i: Intent) { i.getStringExtra("aba")?.let { n -> Aba.entries.firstOrNull { it.name.equals(n, true) } }?.let { aba = it }; i.removeExtra("aba") }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); lerAba(i) }

    override fun onResume() { super.onResume(); FreioService.ajustar(this); Gastos.aoAbrir(this); volta++ }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        lerAba(intent)
        setContent {
            Tema {
                var editando by remember { mutableStateOf<Item?>(null) }
                BackHandler(aba != Aba.HOJE) { aba = Aba.HOJE }
                Scaffold(
                    containerColor = Fundo,
                    bottomBar = {
                        NavigationBar(containerColor = Painel) {
                            Aba.entries.forEach { a ->
                                NavigationBarItem(aba == a, { aba = a }, icon = { Icon(a.icone, null) }, label = { Text(a.nome, fontSize = 12.sp, maxLines = 1) },
                                    colors = NavigationBarItemDefaults.colors(indicatorColor = Linha, selectedIconColor = Osso, selectedTextColor = Osso, unselectedIconColor = Cinza, unselectedTextColor = Cinza))
                            }
                        }
                    },
                ) { p ->
                    key(aba) {
                        Column(Modifier.padding(p).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 20.dp)) {
                            when (aba) {
                                Aba.HOJE -> Hoje(volta, { aba = Aba.ESTUDO }) { aba = Aba.AJUSTES }
                                Aba.ESTUDO -> TelaEstudo()
                                Aba.FREIO -> TelaFreio(volta) { aba = Aba.AJUSTES }
                                Aba.ALARMES -> Alarmes { editando = it }
                                Aba.AJUSTES -> Ajustes(volta)
                            }
                        }
                    }
                }
                editando?.let { Editor(it) { editando = null } }
            }
        }
    }
}

enum class Aba(val nome: String, val icone: ImageVector) {
    HOJE("Hoje", Icons.Default.Home), ESTUDO("Estudo", Icons.Default.Create), FREIO("Freio", Icons.Default.Lock), ALARMES("Alarmes", Icons.Default.Notifications), AJUSTES("Ajustes", Icons.Default.Settings)
}

private val BR = Locale("pt", "BR")
val NOMES = listOf("seg", "ter", "qua", "qui", "sex", "sáb", "dom")
fun dias(d: Set<Int>) = when {
    d.isEmpty() || d.size == 7 -> "todo dia"
    d == setOf(1, 2, 3, 4, 5) -> "seg a sex"
    else -> d.sorted().joinToString(", ") { NOMES[it - 1] }
}

@Composable
fun Titulo(t: String) = Text(t, Modifier.padding(bottom = 16.dp), fontFamily = Fell, fontSize = 34.sp, lineHeight = 38.sp)

@Composable
private fun Hoje(volta: Int, estudar: () -> Unit, ajustes: () -> Unit) {
    val c = LocalContext.current
    Dados.versao
    val hoje = remember(volta) { LocalDate.now() }
    val agora = remember(volta, Dados.versao) { LocalTime.now() }
    Titulo(hoje.format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM", BR)).replaceFirstChar { it.uppercase() })
    val faltam = remember(volta) { pendencias(c).count { !it.ok } }
    if (faltam > 0) Cartao("Falta liberar o app") {
        Text(if (faltam == 1) "Uma permissão está desligada. Sem ela, parte do app não funciona." else "$faltam permissões estão desligadas. Sem elas, parte do app não funciona.", color = Cinza)
        Spacer(Modifier.height(12.dp)); Botao("Ver o que falta") { ajustes() }
    }
    CartaoEstudo(estudar)
    val metas = Dados.config.itens.filter { it.meta && it.ativo && it.valeEm(hoje) }.sortedBy { it.hora }
    Cartao("Metas do dia") {
        if (metas.isEmpty()) Text("Nenhuma meta para hoje. Crie uma em Alarmes e marque \"é meta do dia\".", color = Cinza)
        metas.forEach { i ->
            val feito = Dados.feitoEm(i.id, hoje)
            val seq = Regras.sequencia(i, hoje) { Dados.feitoEm(i.id, it) != null }
            fun trocar() { Dados.marcar(i.id, feito == null); if (feito == null) { Agenda.cancelarExtra(c, i.id); c.getSystemService(NotificationManager::class.java).cancel(i.id, 1) } }
            Row(Modifier.fillMaxWidth().clickable { trocar() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(feito != null, { trocar() })
                Column(Modifier.weight(1f)) {
                    Text(i.titulo, fontSize = 17.sp, color = if (feito != null) Cinza else Osso, textDecoration = if (feito != null) TextDecoration.LineThrough else null)
                    Text(if (feito != null) "feito às $feito" else "${i.hora}", fontSize = 14.sp, color = if (feito == null && agora > i.hora) Vermelho else Cinza)
                }
                if (seq > 1) Text("$seq dias seguidos", fontSize = 14.sp, color = Verde)
            }
        }
    }
    val f = Dados.config.freio
    Cartao("Freio hoje") { if (f.ligado) ResumoFreio(f) else Text("O freio está desligado.", color = Vermelho) }
    if (Gastos.ligado) CartaoGastos()
    if (Dados.config.link.isNotBlank()) Botao("Abrir a Central completa", Modifier.fillMaxWidth(), cheio = false) { abrir(c, Intent(Intent.ACTION_VIEW, Uri.parse(Dados.config.link))) }
}

@Composable
fun ResumoFreio(f: Freio) {
    f.apps.filter { it.ativo }.forEach { a ->
        val uso = Dados.uso(a.pkg); val r = if (a.limite > 0) (uso / 60f / a.limite).coerceIn(0f, 1f) else 1f
        Row(Modifier.padding(top = 6.dp)) { Text(a.nome, Modifier.weight(1f)); Text("${minutos(uso)} de ${a.limite} min", color = Cinza) }
        LinearProgressIndicator({ r }, Modifier.fillMaxWidth().padding(vertical = 8.dp), color = if (r >= 1f) Vermelho else if (r >= .7f) Ambar else Verde, trackColor = Linha, drawStopIndicator = {})
    }
    val desistiu = Dados.conta("desistiu"); val abriu = Dados.conta("abriu"); val reels = Dados.conta("reels")
    Text("Desistiu $desistiu ${vezes(desistiu)}, abriu $abriu." + if (reels > 0) " Reels barrado $reels ${vezes(reels)}." else "", Modifier.padding(top = 6.dp), color = Cinza)
}
private fun vezes(n: Int) = if (n == 1) "vez" else "vezes"

@Composable
private fun Alarmes(editar: (Item) -> Unit) {
    Titulo("Alarmes e avisos")
    Botao("Novo", Modifier.fillMaxWidth()) { editar(Item(UUID.randomUUID().toString(), "", hora = LocalTime.of(8, 0))) }
    Spacer(Modifier.height(14.dp))
    Dados.config.itens.sortedBy { it.hora }.forEach { i ->
        Cartao {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { editar(i) }) {
                    Text("${i.hora}", fontWeight = FontWeight.Light, fontSize = 32.sp, color = if (i.ativo) Osso else Cinza)
                    Text(i.titulo, fontSize = 17.sp, color = if (i.ativo) Osso else Cinza)
                    Text((if (i.alarme) "alarme" else "aviso") + ", " + dias(i.dias) + if (i.meta) ", meta" else "", fontSize = 14.sp, color = Cinza)
                }
                Switch(i.ativo, { v -> Dados.mudar { c -> c.copy(itens = c.itens.map { if (it.id == i.id) it.copy(ativo = v) else it }) } })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Editor(i: Item, fechar: () -> Unit) {
    val existe = Dados.config.itens.any { it.id == i.id }
    var titulo by remember { mutableStateOf(i.titulo) }
    var texto by remember { mutableStateOf(i.texto) }
    var d by remember { mutableStateOf(i.dias) }
    var alarme by remember { mutableStateOf(i.alarme) }
    var meta by remember { mutableStateOf(i.meta) }
    var cobrar by remember { mutableStateOf(i.cobrar) }
    val hora = rememberTimePickerState(i.hora.hour, i.hora.minute, true)
    ModalBottomSheet(fechar, sheetState = rememberModalBottomSheetState(true), containerColor = Painel) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            TimeInput(hora, Modifier.align(Alignment.CenterHorizontally))
            OutlinedTextField(titulo, { titulo = it }, Modifier.fillMaxWidth(), label = { Text("Nome") }, singleLine = true)
            OutlinedTextField(texto, { texto = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Texto do aviso") })
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NOMES.forEachIndexed { k, n -> FilterChip(k + 1 in d, { d = if (k + 1 in d) d - (k + 1) else d + (k + 1) }, { Text(n) }) }
            }
            Text("Nenhum dia marcado vale todo dia.", fontSize = 14.sp, color = Cinza)
            Chave("Tocar como alarme", "Tela cheia, som até você parar.", alarme) { alarme = it }
            Chave("É meta do dia", "Aparece em Hoje para marcar.", meta) { meta = it }
            if (meta && !alarme) Chave("Cobrar", "Avisa de novo a cada ${Regras.COBRAR_MIN} min, até ${Regras.COBRAR_VEZES} vezes.", cobrar) { cobrar = it }
            Spacer(Modifier.height(12.dp))
            Botao("Salvar", Modifier.fillMaxWidth(), ativo = titulo.isNotBlank()) {
                val novo = i.copy(titulo = titulo.trim(), texto = texto.trim(), hora = LocalTime.of(hora.hour, hora.minute), dias = if (d.size == 7) emptySet() else d, alarme = alarme, meta = meta, cobrar = cobrar && meta && !alarme, ativo = true)
                Dados.mudar { c -> c.copy(itens = c.itens.filter { it.id != i.id } + novo) }; fechar()
            }
            if (existe) TextButton({ Dados.mudar { c -> c.copy(itens = c.itens.filter { it.id != i.id }) }; fechar() }, Modifier.fillMaxWidth()) { Text("Apagar", color = Vermelho) }
        }
    }
}

@Composable
fun Chave(t: String, sub: String?, v: Boolean, ativo: Boolean = true, mudar: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 10.dp)) { Text(t, fontSize = 16.sp); if (sub != null) Text(sub, fontSize = 14.sp, color = Cinza) }
    Switch(v, mudar, enabled = ativo)
}

@Composable
fun Passo(t: String, v: Int, passo: Int, faixa: IntRange, un: String, ativo: Boolean = true, mudar: (Int) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(t, Modifier.weight(1f))
    TextButton({ mudar((v - passo).coerceIn(faixa)) }, enabled = ativo) { Text("−", fontSize = 22.sp) }
    Text("$v $un")
    TextButton({ mudar((v + passo).coerceIn(faixa)) }, enabled = ativo) { Text("+", fontSize = 22.sp) }
}

class Pendencia(val nome: String, val porque: String, val ok: Boolean, val confirmar: String? = null, val abrir: () -> Unit)

/** Quando o aparelho não deixa ler a chave, vale a palavra da pessoa. */
private fun doXiaomi(c: Context, nome: String, porque: String, op: Int, abrir: () -> Unit): Pendencia {
    val v = Xiaomi.ligada(c, op); val chave = "xiaomi:$op"
    return Pendencia(nome, porque, v ?: Dados.confirmado(chave), if (v == null) chave else null, abrir)
}

fun abrir(c: Context, i: Intent) = try { c.startActivity(i) } catch (e: Exception) { Toast.makeText(c, "Não consegui abrir essa tela neste celular.", Toast.LENGTH_LONG).show() }

@SuppressLint("BatteryLife")
fun pendencias(c: Context, pedirAviso: () -> Unit = {}): List<Pendencia> {
    val nm = c.getSystemService(NotificationManager::class.java)
    val pacote = Uri.parse("package:${c.packageName}")
    return buildList {
        add(Pendencia("Notificações", "Avisos e metas.", nm.areNotificationsEnabled(), abrir = pedirAviso))
        if (Build.VERSION.SDK_INT in 31..32) add(Pendencia("Alarmes exatos", "Tocar na hora certa.", Agenda.podeExato(c)) { abrir(c, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pacote)) })
        if (Build.VERSION.SDK_INT >= 34) add(Pendencia("Alarme em tela cheia", "Aparecer com o celular bloqueado.", nm.canUseFullScreenIntent()) { abrir(c, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pacote)) })
        add(Pendencia("Sem economia de bateria", "O sistema não derruba o app.", c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)) { abrir(c, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pacote)) })
        if (Xiaomi.eh) {
            add(doXiaomi(c, "Mostrar na tela de bloqueio", "Para o alarme aparecer com o celular bloqueado.", Xiaomi.BLOQUEADA) { abrir(c, Xiaomi.permissoes(c)) })
            add(doXiaomi(c, "Início automático", "Para o app voltar sozinho. O celular pode desligar isto a cada atualização.", Xiaomi.INICIO) { abrir(c, Xiaomi.inicio()) })
        }
        if (Dados.config.freio.ligado) {
            add(Pendencia("Acesso ao uso", "Saber quando o Instagram abre.", Permissoes.uso(c)) { abrir(c, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
            if (Xiaomi.eh) {
                val per = { abrir(c, Xiaomi.permissoes(c)) }
                add(doXiaomi(c, "Janelas em segundo plano", "Sem isto a pausa não abre. A chave se chama \"Abrir novas janelas enquanto executa em segundo plano\".", Xiaomi.JANELAS, per))
            }
            add(Pendencia("Aparecer sobre outros apps", "Mostrar a pausa.", Permissoes.sobrepor(c)) { abrir(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pacote)) })
            if (BuildConfig.TEM_BARREIRA && Dados.config.freio.barrarReels) add(Pendencia("Acessibilidade", "Reconhecer a tela do Reels. O app lê só Instagram e YouTube.", Barreira.ligada(c)) { abrir(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        }
    }
}

@Composable
private fun Ajustes(volta: Int) {
    val c = LocalContext.current
    var rodada by remember { mutableIntStateOf(0) }
    val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        rodada++
        if (!ok) abrir(c, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
    }
    val lista = remember(volta, rodada, Dados.config) {
        pendencias(c) {
            if (Build.VERSION.SDK_INT >= 33) pedir.launch(Manifest.permission.POST_NOTIFICATIONS)
            else abrir(c, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
        }
    }
    Titulo("Ajustes")
    Cartao("Permissões") {
        lista.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) { Text(p.nome, fontSize = 16.sp); Text(p.porque, fontSize = 14.sp, color = Cinza) }
                if (p.ok) Text("ok", color = Verde) else Column(horizontalAlignment = Alignment.End) {
                    Botao("Liberar", cheio = false) { p.abrir() }
                    p.confirmar?.let { k -> TextButton({ Dados.confirmar(k); rodada++ }) { Text("Já liberei") } }
                }
            }
        }
        if (lista.any { !it.ok && it.nome in setOf("Acesso ao uso", "Acessibilidade") }) {
            Text("Apareceu \"Acesso negado\"?", Modifier.padding(top = 12.dp), color = Ambar)
            Text("É uma trava do Android para apps instalados por fora da loja. Para abrir:\n1. Toque em Liberar e veja a mensagem de acesso negado. Isso faz a opção existir.\n2. Volte aqui e toque em Abrir informações do app.\n3. Toque nos três pontos no alto e em \"Permitir configurações restritas\".\n4. Volte e toque em Liberar de novo.", Modifier.padding(top = 4.dp), fontSize = 14.sp, lineHeight = 21.sp, color = Cinza)
        }
        TextButton({ abrir(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }) { Text("Abrir informações do app") }
    }
    LigarGastos()
    Cartao("Testar") {
        val teste = Item("teste", "Teste da Central", "Se você está lendo isto, os avisos funcionam.", LocalTime.now())
        Botao("Aviso agora", Modifier.fillMaxWidth(), cheio = false) { Agenda.avisar(c, teste, 0) }
        Spacer(Modifier.height(8.dp))
        Text("Para testar o alarme, crie um para daqui a dois minutos e bloqueie o celular.", fontSize = 14.sp, color = Cinza)
    }
    Text("Versão ${BuildConfig.VERSION_NAME}. Os dados ficam só neste celular.", fontSize = 14.sp, color = Cinza)
}
