package ai.lifemanager.escalator.assist

import ai.lifemanager.escalator.ui.theme.AssistantPalette
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

@Composable
fun MarkdownText(
    markdown: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    codeBackground: Color = AssistantPalette.SurfaceElevated
) {
    val parsed = remember(markdown, codeBackground) {
        MarkdownParser.parse(markdown, codeBackground)
    }
    Text(
        text = parsed,
        style = style,
        color = color,
        modifier = modifier
    )
}
