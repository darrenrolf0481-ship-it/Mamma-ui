package com.example.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

private val inline = Regex("""\*\*([^*\n]+)\*\*|`([^`\n]+)`""")

@Composable
internal fun MessageText(content: String, color: Color) {
    val formatted = remember(content) {
        buildAnnotatedString {
            var code = false
            content.lines().forEachIndexed { i, line ->
                if (line.startsWith("```")) {
                    code = !code
                    return@forEachIndexed
                }
                if (i > 0 && length > 0) append("\n")
                if (code) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(line) }
                    return@forEachIndexed
                }
                val heading = line.startsWith("# ") || line.startsWith("## ")
                val body = when {
                    heading -> line.substringAfter(' ')
                    line.startsWith("- ") || line.startsWith("* ") -> "• " + line.drop(2)
                    else -> line
                }
                if (heading) pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp))
                var start = 0
                inline.findAll(body).forEach { match ->
                    append(body.substring(start, match.range.first))
                    val bold = match.groups[1] != null
                    withStyle(if (bold) SpanStyle(fontWeight = FontWeight.Bold)
                        else SpanStyle(fontFamily = FontFamily.Monospace)) {
                        append(match.groupValues[if (bold) 1 else 2])
                    }
                    start = match.range.last + 1
                }
                append(body.substring(start))
                if (heading) pop()
            }
        }
    }
    Text(formatted, style = MaterialTheme.typography.bodyLarge, color = color)
}
