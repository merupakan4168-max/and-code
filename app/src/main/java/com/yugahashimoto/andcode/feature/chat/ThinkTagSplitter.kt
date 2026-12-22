package com.yugahashimoto.andcode.feature.chat

/**
 * Splits inline `...` reasoning that some providers return inside the normal reply text.
 *
 * OpenCode-compatible gateways normally stream reasoning as its own part. When a gateway such as
 * crowllm instead forwards DeepSeek-style reasoning with the raw tags inline, the chat rendered
 * the tags as plain text. [splitThinkTags] turns those blocks back into reasoning segments, and
 * [splitChatPart] maps them onto [ChatPart.Reasoning] and [ChatPart.Text].
 */
internal sealed interface ThinkSegment {
    val text: String

    data class Text(override val text: String) : ThinkSegment

    data class Reasoning(override val text: String) : ThinkSegment
}

private const val THINK_OPEN = "<think>"

private const val THINK_CLOSE = "</think>"

/**
 * Splits [text] at `...` and `...` tags (case-insensitive). A tag that never closes keeps
 * the rest of the text as reasoning. When [holdPartialTag] is true, a trailing fragment that
 * could still grow into a tag is left out, so a streamed delta does not flicker a stray `<`.
 */
internal fun splitThinkTags(
    text: String,
    holdPartialTag: Boolean = false,
    unclosedAsText: Boolean = false,
): List<ThinkSegment> {
    if (!text.contains('<')) return listOf(ThinkSegment.Text(text))
    val segments = mutableListOf<ThinkSegment>()
    val buffer = StringBuilder()
    var index = 0
    var inThink = false
    var unclosedRemainder = false

    fun emit() {
        if (buffer.isEmpty()) return
        segments +=
            if (inThink && !unclosedRemainder) {
                ThinkSegment.Reasoning(buffer.toString())
            } else {
                ThinkSegment.Text(buffer.toString())
            }
        buffer.clear()
    }

    while (index < text.length) {
        val tag = if (inThink) THINK_CLOSE else THINK_OPEN
        val found = indexOfIgnoreCase(text, tag, index)
        if (found < 0) {
            buffer.append(text, index, text.length)
            if (inThink && unclosedAsText) unclosedRemainder = true
            index = text.length
            break
        }
        buffer.append(text, index, found)
        emit()
        index = found + tag.length
        inThink = !inThink
    }
    emit()

    if (holdPartialTag && segments.isNotEmpty()) {
        val last = segments.removeAt(segments.lastIndex)
        val kept = dropPartialTagSuffix(last.text, if (inThink) THINK_CLOSE else THINK_OPEN)
        if (kept.isNotEmpty()) {
            segments +=
                if (last is ThinkSegment.Reasoning) ThinkSegment.Reasoning(kept) else ThinkSegment.Text(kept)
        }
    }
    return segments
}

private fun dropPartialTagSuffix(text: String, tag: String): String {
    val longest = minOf(text.length, tag.length - 1)
    for (length in longest downTo 1) {
        if (text.regionMatches(text.length - length, tag, 0, length, ignoreCase = true)) {
            return text.dropLast(length)
        }
    }
    return text
}

private fun indexOfIgnoreCase(text: String, needle: String, start: Int): Int {
    var index = start
    while (index <= text.length - needle.length) {
        if (text.regionMatches(index, needle, 0, needle.length, ignoreCase = true)) return index
        index++
    }
    return -1
}

/**
 * Maps one chat part to the parts that should be displayed. A [ChatPart.Text] that carries
 * inline think tags becomes reasoning parts plus visible text parts, in the order they appeared.
 * Text without tags comes back unchanged, so stored ids and snapshots keep working.
 */
internal fun splitChatPart(
    part: ChatPart,
    holdPartialTag: Boolean = false,
    unclosedAsText: Boolean = true,
): List<ChatPart> {
    if (part !is ChatPart.Text) return listOf(part)
    val segments = splitThinkTags(part.text, holdPartialTag, unclosedAsText)
    val only = segments.singleOrNull()
    if (only is ThinkSegment.Text && only.text == part.text) return listOf(part)
    val out = mutableListOf<ChatPart>()
    var textCount = 0
    var reasoningCount = 0
    for (segment in segments) {
        val value = segment.text.trim()
        if (value.isEmpty()) continue
        when (segment) {
            is ThinkSegment.Text -> {
                val id = if (textCount == 0) part.id else "${part.id}:text:$textCount"
                out +=
                    part.copy(
                        id = id,
                        text = value,
                        asyncQuestions = if (textCount == 0) part.asyncQuestions else emptyList(),
                    )
                textCount++
            }
            is ThinkSegment.Reasoning -> {
                out += ChatPart.Reasoning("${part.id}:reasoning:$reasoningCount", value)
                reasoningCount++
            }
        }
    }
    return out
}

/** Removes inline think tags from a session title handed down by the runtime. */
internal fun stripThinkTagsFromTitle(title: String): String {
    if (!title.contains('<')) return title
    val segments = splitThinkTags(title, holdPartialTag = true, unclosedAsText = true)
    val visible = segments.filterIsInstance<ThinkSegment.Text>().joinToString(" ") { it.text }.trim()
    if (visible.isNotEmpty()) return visible
    val reasoning = segments.filterIsInstance<ThinkSegment.Reasoning>().joinToString(" ") { it.text }.trim()
    return reasoning.ifBlank { title.replace(THINK_OPEN, "").replace(THINK_CLOSE, "").trim() }
}
