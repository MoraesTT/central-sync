package br.central.app

import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalTime

@OptIn(ExperimentalTextApi::class)
private fun peso(n: Int) = Font(R.font.gabarito, FontWeight(n), variationSettings = FontVariation.Settings(FontVariation.weight(n)))
val Gabarito = FontFamily(peso(400), peso(600), peso(800))
private val Letra = TextStyle(fontFamily = Gabarito, fontWeight = FontWeight(600), fontSize = 20.sp, lineHeight = 26.sp)
val Titulo = TextStyle(fontFamily = Gabarito, fontWeight = FontWeight(800), fontSize = 34.sp, lineHeight = 37.sp, letterSpacing = (-.8).sp)
private val Vinho = Color(0xFF2B0510)

/** 7h30, 22h: do jeito que a página escreve. */
fun horaCurta(t: LocalTime) = "${t.hour}h" + if (t.minute > 0) "%02d".format(t.minute) else ""

@Composable
private fun Texto(conteudo: @Composable () -> Unit) = MaterialTheme(typography = Typography(bodyLarge = Letra, labelLarge = Letra)) { CompositionLocalProvider(LocalContentColor provides Color.White) { ProvideTextStyle(Letra, conteudo) } }

@Composable
fun Botao(texto: String, fundo: Color, letra: Color, acao: () -> Unit) = Button(
    acao, Modifier.fillMaxWidth().heightIn(min = 62.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(fundo, letra),
) { Text(texto, fontWeight = FontWeight(800)) }

/** O céu do alarme, sem a paisagem: aparece quando a página não abre. */
@Composable
fun Ceu(conteudo: @Composable ColumnScope.() -> Unit) = Texto {
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0B1540), Color(0xFF1D3272), Color(0xFF3D5A9C)))).safeDrawingPadding().padding(24.dp, 28.dp), content = conteudo)
}

/** Porta de aço que desce sobre o app bloqueado. */
@Composable
fun Portao(app: String, antes: String, hora: String?, motivo: String, sair: () -> Unit) = Texto {
    val parado = Settings.Global.getFloat(LocalContext.current.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    val y = remember { Animatable(if (parado) 0f else -1f) }
    LaunchedEffect(Unit) { y.animateTo(0f, keyframes { durationMillis = 620; -1f at 0 using CubicBezierEasing(.5f, 0f, .8f, .6f); 0f at 420; -.024f at 508; 0f at 620 }) }
    Box(Modifier.fillMaxSize().background(Vinho)) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = y.value * size.height }) {
            Canvas(Modifier.fillMaxSize()) {
                val passo = 36.dp.toPx(); var t = 0f
                while (t < size.height) {
                    drawRect(Color(0xFFD81E2C), Offset(0f, t), Size(size.width, passo))
                    drawRect(Color(0xFFEE4450), Offset(0f, t), Size(size.width, 3.dp.toPx()))
                    drawRect(Color(0xFFBD1622), Offset(0f, t + 24.dp.toPx()), Size(size.width, 9.dp.toPx()))
                    drawRect(Color(0xFF96101A), Offset(0f, t + 33.dp.toPx()), Size(size.width, 3.dp.toPx()))
                    t += passo
                }
                drawRect(Color(0xFF38050A), Offset(0f, size.height - 22.dp.toPx()), Size(size.width, 22.dp.toPx()))
            }
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp, 28.dp)) {
                Text(app, fontWeight = FontWeight(800), fontSize = 24.sp)
                Spacer(Modifier.weight(1f))
                Text(antes, fontWeight = FontWeight(800), fontSize = 26.sp)
                Text(hora ?: "Não abre", style = Titulo, fontSize = if (hora != null) 104.sp else 66.sp, lineHeight = if (hora != null) 104.sp else 68.sp, letterSpacing = (-4).sp, softWrap = false)
                Text(motivo, Modifier.padding(top = 8.dp))
                Spacer(Modifier.weight(1f))
                Cadeado(Modifier.size(84.dp, 103.dp).align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(16.dp))
                Botao("Sair", Vinho, Color.White, sair)
                Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun Cadeado(m: Modifier) = Canvas(m) {
    val u = size.width / 44f
    fun o(x: Float, y: Float) = Offset(x * u, y * u)
    drawArc(Color(0xFFE9EDF0), 180f, 180f, false, o(11f, 4f), Size(22 * u, 22 * u), style = Stroke(6 * u))
    drawLine(Color(0xFFE9EDF0), o(11f, 14.8f), o(11f, 26f), 6 * u); drawLine(Color(0xFFE9EDF0), o(33f, 14.8f), o(33f, 26f), 6 * u)
    drawRoundRect(Color(0xFFFFC94A), o(3f, 23f), Size(38 * u, 29 * u), CornerRadius(5 * u))
    drawCircle(Vinho, 4 * u, o(22f, 35f)); drawLine(Vinho, o(22f, 36f), o(22f, 45f), 4 * u)
}
