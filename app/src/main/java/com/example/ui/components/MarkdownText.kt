package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.core.security.UrlSafetyValidator
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalCairnSemantics

private sealed interface MarkdownBlock {
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Bullet(val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val context = LocalContext.current

    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.CodeBlock -> CodeBlockView(language = block.language, code = block.code)
                    is MarkdownBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge
                            2 -> MaterialTheme.typography.titleMedium
                            else -> MaterialTheme.typography.titleSmall
                        }
                        Text(
                            text = formatInlineMarkdown(block.text),
                            style = style,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    is MarkdownBlock.Bullet -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            ClickableMarkdownLine(
                                text = block.text,
                                modifier = Modifier.weight(1f),
                                onOpenUrl = { url -> openSafeExternalUrl(context, url) }
                            )
                        }
                    }
                    is MarkdownBlock.Paragraph -> {
                        ClickableMarkdownLine(
                            text = block.text,
                            onOpenUrl = { url -> openSafeExternalUrl(context, url) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClickableMarkdownLine(
    text: String,
    modifier: Modifier = Modifier,
    onOpenUrl: (String) -> Unit,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val annotated = remember(text, primaryColor, codeBg) {
        formatInlineMarkdown(text, primaryColor, codeBg)
    }
    val textColor = MaterialTheme.colorScheme.onSurface
    @Suppress("DEPRECATION")
    ClickableText(
        text = annotated,
        style = MaterialTheme.typography.bodyLarge.copy(color = textColor),
        modifier = modifier,
        onClick = { offset ->
            annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                .firstOrNull()?.let { onOpenUrl(it.item) }
        }
    )
}

@Composable
private fun CodeBlockView(language: String, code: String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    val semantics = LocalCairnSemantics.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(semantics.surfaceElevated)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = language.ifBlank { "code" },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            IconButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Code snippet", code))
                    copied = true
                },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = if (copied) "Copied code" else "Copy code",
                    tint = if (copied) semantics.success else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(12.dp)
        ) {
            Text(
                text = code,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    val lines = raw.replace("\r\n", "\n").split("\n")
    val out = mutableListOf<MarkdownBlock>()
    val paraBuf = mutableListOf<String>()
    var inCode = false
    var codeLang = ""
    val codeBuf = mutableListOf<String>()

    fun flushPara() {
        if (paraBuf.isNotEmpty()) {
            out += MarkdownBlock.Paragraph(paraBuf.joinToString("\n"))
            paraBuf.clear()
        }
    }

    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                flushPara()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                codeBuf.clear()
            } else {
                out += MarkdownBlock.CodeBlock(codeLang, codeBuf.joinToString("\n"))
                inCode = false
                codeLang = ""
            }
            continue
        }
        if (inCode) {
            codeBuf += line
            continue
        }
        when {
            trimmed.isEmpty() -> flushPara()
            trimmed.startsWith("### ") -> {
                flushPara(); out += MarkdownBlock.Heading(3, trimmed.removePrefix("### "))
            }
            trimmed.startsWith("## ") -> {
                flushPara(); out += MarkdownBlock.Heading(2, trimmed.removePrefix("## "))
            }
            trimmed.startsWith("# ") -> {
                flushPara(); out += MarkdownBlock.Heading(1, trimmed.removePrefix("# "))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                flushPara(); out += MarkdownBlock.Bullet(trimmed.drop(2))
            }
            else -> paraBuf += line
        }
    }
    if (inCode) {
        out += MarkdownBlock.CodeBlock(codeLang, codeBuf.joinToString("\n"))
    }
    flushPara()
    return out
}

@Composable
private fun formatInlineMarkdown(text: String): AnnotatedString =
    formatInlineMarkdown(text, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surfaceVariant)

private fun formatInlineMarkdown(
    text: String,
    linkColor: androidx.compose.ui.graphics.Color,
    codeBg: androidx.compose.ui.graphics.Color,
): AnnotatedString {
    val linkRegex = Regex("""\[([^\]]+)]\((https?://[^)\s]+)\)""")
    val boldRegex = Regex("""\*\*([^*]+)\*\*""")
    val codeRegex = Regex("""`([^`]+)`""")

    return buildAnnotatedString {
        var idx = 0
        while (idx < text.length) {
            val nextLink = linkRegex.find(text, idx)
            val nextBold = boldRegex.find(text, idx)
            val nextCode = codeRegex.find(text, idx)
            val earliest = listOfNotNull(nextLink, nextBold, nextCode).minByOrNull { it.range.first }

            if (earliest == null) {
                append(text.substring(idx))
                break
            }
            if (earliest.range.first > idx) {
                append(text.substring(idx, earliest.range.first))
            }
            when (earliest) {
                nextLink -> {
                    val label = earliest.groupValues[1]
                    val url = earliest.groupValues[2]
                    pushStringAnnotation(tag = "URL", annotation = url)
                    withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                        append(label)
                    }
                    pop()
                }
                nextBold -> {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                        append(earliest.groupValues[1])
                    }
                }
                nextCode -> {
                    withStyle(SpanStyle(fontFamily = JetBrainsMonoFamily, background = codeBg)) {
                        append(" ${earliest.groupValues[1]} ")
                    }
                }
            }
            idx = earliest.range.last + 1
        }
    }
}

fun openSafeExternalUrl(context: Context, url: String) {
    if (UrlSafetyValidator.validateUrlSyntax(url).isSuccess) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
