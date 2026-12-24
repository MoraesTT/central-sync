package br.central.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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

/** As mesmas cores da página: uma cor cheia por assunto e tinta escura em cima. */
val Tinta = Color(0xFF15140F)
val Papel = Color(0xFFF6F2E7)
val CorFreio = Color(0xFFFF6B4A)
val CorAlarme = Color(0xFFC7ADFF)

@OptIn(ExperimentalTextApi::class)
private fun peso(n: Int) = Font(R.font.onest, FontWeight(n), variationSettings = FontVariation.Settings(FontVariation.weight(n)))
val Onest = FontFamily(peso(400), peso(650), peso(750))
private val Letra = TextStyle(fontFamily = Onest, fontSize = 17.sp, lineHeight = 24.sp)
val Titulo = TextStyle(fontFamily = Onest, fontWeight = FontWeight(750), fontSize = 46.sp, lineHeight = 47.sp, letterSpacing = (-1.6).sp)

/** Tela de uma cor só. */
@Composable
fun Tela(cor: Color, conteudo: @Composable ColumnScope.() -> Unit) = MaterialTheme(typography = Typography(bodyLarge = Letra, labelLarge = Letra)) {
    Surface(Modifier.fillMaxSize(), color = cor, contentColor = Tinta) { Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp, 28.dp), content = conteudo) }
}

@Composable
fun Botao(texto: String, cheio: Boolean = true, ativo: Boolean = true, acao: () -> Unit) = Button(
    acao, Modifier.fillMaxWidth().heightIn(min = 56.dp), ativo, CircleShape,
    ButtonDefaults.buttonColors(if (cheio) Tinta else Tinta.copy(alpha = .14f), if (cheio) Papel else Tinta, Tinta.copy(alpha = .08f), Tinta.copy(alpha = .5f)),
) { Text(texto, fontWeight = FontWeight(650)) }
