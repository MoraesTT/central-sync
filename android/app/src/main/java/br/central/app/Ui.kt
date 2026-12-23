package br.central.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Fundo = Color(0xFF0A0A0A)
val Painel = Color(0xFF121212)
val Linha = Color(0xFF2E2E2E)
val Osso = Color(0xFFEFE9DE)
val Cinza = Color(0xFF9A948A)
val Verde = Color(0xFF8CC98F)
val Vermelho = Color(0xFFE8604F)
val Ambar = Color(0xFFE0B25A)
val Fell = FontFamily(Font(R.font.fell))

@Composable
fun Tema(conteudo: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(
        primary = Osso, onPrimary = Fundo, background = Fundo, onBackground = Osso, surface = Fundo, onSurface = Osso, onSurfaceVariant = Cinza,
        primaryContainer = Linha, onPrimaryContainer = Osso, surfaceContainer = Painel, surfaceContainerHigh = Painel, surfaceContainerHighest = Linha, secondaryContainer = Linha, onSecondaryContainer = Osso, outline = Cinza, outlineVariant = Linha, error = Vermelho,
    ),
) { Surface(color = Fundo, contentColor = Osso, content = conteudo) }

@Composable
fun Botao(texto: String, m: Modifier = Modifier, cheio: Boolean = true, ativo: Boolean = true, acao: () -> Unit) {
    val forma = RoundedCornerShape(3.dp)
    if (cheio) Button(acao, m.heightIn(min = 52.dp), ativo, forma) { Text(texto, fontSize = 16.sp) }
    else OutlinedButton(acao, m.heightIn(min = 52.dp), ativo, forma, border = BorderStroke(1.dp, Linha)) { Text(texto, fontSize = 16.sp) }
}

@Composable
fun Cartao(titulo: String? = null, conteudo: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth().padding(bottom = 14.dp), RoundedCornerShape(3.dp), color = Painel, border = BorderStroke(1.dp, Linha)) {
        Column(Modifier.padding(18.dp)) {
            if (titulo != null) Text(titulo, Modifier.padding(bottom = 10.dp), fontFamily = Fell, fontSize = 21.sp)
            conteudo()
        }
    }
