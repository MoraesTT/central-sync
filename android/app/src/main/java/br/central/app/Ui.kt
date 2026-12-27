package br.central.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
private fun peso(n: Int) = Font(R.font.instrument, FontWeight(n), variationSettings = FontVariation.Settings(FontVariation.weight(n)))
private val Instrument = FontFamily(peso(400), peso(600))
private val Letra = TextStyle(fontFamily = Instrument, fontWeight = FontWeight(400), fontSize = 18.sp, lineHeight = 26.sp)
val Titulo = TextStyle(fontFamily = Instrument, fontWeight = FontWeight(600), fontSize = 28.sp, lineHeight = 34.sp)

// As mesmas cores do app.css no escuro.
private val Fundo = Color(0xFF101312)
val Claro = Color(0xFFEDF0EE)
val Cinza = Color(0xFFA7AEAA)
val Grafite = Color(0xFF242927)

/** 7h30, 22h: do jeito que a página escreve. */
fun horaCurta(t: LocalTime) = "${t.hour}h" + if (t.minute > 0) "%02d".format(t.minute) else ""

@Composable
fun Botao(texto: String, fundo: Color, letra: Color, acao: () -> Unit) = Button(
    acao, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(fundo, letra),
) { Text(texto, fontWeight = FontWeight(600)) }

/** Tela cheia escura: o bloqueio e o alarme de reserva, que aparece quando a página não abre. */
@Composable
fun Tela(conteudo: @Composable ColumnScope.() -> Unit) = MaterialTheme(typography = Typography(bodyLarge = Letra, labelLarge = Letra)) {
    CompositionLocalProvider(LocalContentColor provides Claro) {
        ProvideTextStyle(Letra) { Column(Modifier.fillMaxSize().background(Fundo).safeDrawingPadding().padding(24.dp, 32.dp, 24.dp, 24.dp), content = conteudo) }
    }
}
