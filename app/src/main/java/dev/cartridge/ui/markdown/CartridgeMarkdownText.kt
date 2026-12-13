package dev.cartridge.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cartridge.R
import dev.cartridge.ui.readableMath
import dev.cartridge.ui.theme.AiBody
import dev.cartridge.ui.theme.CodeBlockShape
import dev.cartridge.ui.theme.Hairline
import dev.cartridge.ui.theme.MonoCode
import dev.cartridge.ui.theme.MonoMeta
import dev.cartridge.ui.theme.Tag
import dev.cartridge.ui.theme.cartridgeColors
import kotlinx.coroutines.delay

@Composable
internal fun CartridgeMarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { CartridgeMarkdownParser.parse(text) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block -> MarkdownBlockView(block) }
    }
}

@Composable
internal fun QuietCopy(text: String, modifier: Modifier = Modifier, label: String? = null) {
    val clipboard = LocalClipboardManager.current
    val colors = cartridgeColors()
    var copied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(copied, text) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }
    val description = if (copied) stringResource(R.string.ui_copied) else label ?: stringResource(R.string.ui_copy)
    Box(
        modifier
            .heightIn(min = 32.dp)
            .semantics { contentDescription = description }
            .clickable {
                clipboard.setText(AnnotatedString(text))
                copied = true
            }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (copied || label != null) {
            Text(description, color = colors.muted, style = MonoMeta)
        } else {
            CopyGlyph(colors.muted)
        }
    }
}

@Composable
private fun MarkdownBlockView(block: MarkdownBlock) {
    when (block) {
        is MarkdownBlock.Heading -> RichInlines(
            block.inlines,
            modifier = Modifier.padding(top = if (block.level == 1) 8.dp else 4.dp, bottom = 2.dp),
            color = cartridgeColors().ink,
            style = headingStyle(block.level),
        )
        is MarkdownBlock.Paragraph -> RichInlines(block.inlines, color = cartridgeColors().ink, style = AiBody)
        is MarkdownBlock.BulletList -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.items.forEach { item ->
                Row(Modifier.fillMaxWidth()) {
                    Text("•", modifier = Modifier.width(18.dp), color = cartridgeColors().muted, style = AiBody)
                    RichInlines(item, modifier = Modifier.weight(1f), color = cartridgeColors().ink, style = AiBody)
                }
            }
        }
        is MarkdownBlock.OrderedList -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.items.forEach { item ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        "${item.number}.",
                        modifier = Modifier.widthIn(min = 22.dp).padding(end = 8.dp),
                        color = cartridgeColors().muted,
                        style = AiBody,
                    )
                    RichInlines(item.inlines, modifier = Modifier.weight(1f), color = cartridgeColors().ink, style = AiBody)
                }
            }
        }
        is MarkdownBlock.Quote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(Modifier.padding(vertical = 2.dp).width(2.dp).fillMaxHeight().background(cartridgeColors().muted))
            RichInlines(
                block.inlines,
                modifier = Modifier.weight(1f).padding(start = 10.dp),
                color = cartridgeColors().muted,
                style = AiBody,
            )
        }
        MarkdownBlock.Divider -> Box(
            Modifier.fillMaxWidth().padding(vertical = 8.dp).height(Hairline).background(cartridgeColors().hairline),
        )
        is MarkdownBlock.CodeBlock -> CodeBlockView(block)
    }
}

@Composable
private fun CodeBlockView(block: MarkdownBlock.CodeBlock) {
    val colors = cartridgeColors()
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceMuted, CodeBlockShape)
            .border(Hairline, colors.hairline, CodeBlockShape),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                block.language ?: "CODE",
                modifier = Modifier.weight(1f),
                color = colors.faint,
                style = MonoMeta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            QuietCopy(block.code)
        }
        Box(Modifier.fillMaxWidth().height(Hairline).background(colors.hairline))
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Text(
                block.code,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                color = colors.ink,
                style = MonoCode,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun RichInlines(
    inlines: List<MarkdownInline>,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val colors = cartridgeColors()
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val inlineContent = mutableMapOf<String, InlineTextContent>()
    var codeIndex = 0
    val annotated = buildAnnotatedString {
        inlines.forEach { span ->
            when (span) {
                is MarkdownInline.Text -> append(softenMath(span.text))
                is MarkdownInline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(softenMath(span.text))
                }
                is MarkdownInline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(softenMath(span.text))
                }
                is MarkdownInline.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    append(softenMath(span.text))
                }
                is MarkdownInline.Code -> {
                    val id = "code$codeIndex"
                    codeIndex += 1
                    val measured = measurer.measure(span.text.ifEmpty { " " }, MonoCode)
                    val pad = with(density) { 8.dp.toPx() }
                    val cap = with(density) { 220.dp.toPx() }
                    val width = with(density) { (measured.size.width + pad).coerceIn(pad, cap).toSp() }
                    val height = with(density) { (measured.size.height + 2.dp.toPx()).toSp() }
                    inlineContent[id] = InlineTextContent(
                        Placeholder(width, height, PlaceholderVerticalAlign.TextCenter),
                    ) {
                        Box(
                            Modifier.fillMaxSize().background(colors.surfaceMuted, Tag).padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                span.text,
                                color = colors.ink,
                                style = MonoCode,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    appendInlineContent(id, span.text)
                }
            }
        }
    }
    if (annotated.isEmpty()) return
    Text(annotated, modifier = modifier, color = color, style = style, inlineContent = inlineContent)
}

@Composable
private fun CopyGlyph(tint: Color) {
    androidx.compose.foundation.Canvas(Modifier.width(14.dp).height(14.dp)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx())
        val radius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx(), 2.dp.toPx())
        drawRoundRect(
            color = tint,
            topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.28f, size.height * 0.08f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.62f, size.height * 0.62f),
            cornerRadius = radius,
            style = stroke,
        )
        drawRoundRect(
            color = tint,
            topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.08f, size.height * 0.30f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.62f, size.height * 0.62f),
            cornerRadius = radius,
            style = stroke,
        )
    }
}

private fun headingStyle(level: Int): TextStyle = when (level) {
    1 -> TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
    2 -> TextStyle(fontSize = 16.5.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium)
    else -> TextStyle(fontSize = 15.5.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
}

private val displayMath = Regex("""(?s)\\\[(.+?)\\\]|\$\$(.+?)\$\$""")
private val inlineParen = Regex("""\\\((.+?)\\\)""")
private val inlineDollar = Regex("""(?<!\$)\$(?!\$)([^$\n]+)\$(?!\$)""")

private fun softenMath(raw: String): String {
    if (!raw.contains('\\') && !raw.contains('$')) return raw
    val displayed = displayMath.replace(raw) { readableMath(it.groupValues[1].ifEmpty { it.groupValues[2] }) }
    val parenthesized = inlineParen.replace(displayed) { readableMath(it.groupValues[1]) }
    return inlineDollar.replace(parenthesized) { readableMath(it.groupValues[1]) }
}
