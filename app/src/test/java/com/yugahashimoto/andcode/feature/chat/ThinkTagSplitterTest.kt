package com.yugahashimoto.andcode.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkTagSplitterTest {
    private val open = "<think>"
    private val close = "</think>"

    @Test
    fun `splits closed think block into reasoning and text parts`() {
        val part = ChatPart.Text("p1", open + "Hello" + close + "\nBefore\nAfter")
        val parts = splitChatPart(part)

        assertEquals(2, parts.size)
        assertEquals("p1:reasoning:0", parts[0].id)
        assertEquals("Hello", (parts[0] as ChatPart.Reasoning).text)
        assertEquals("p1", parts[1].id)
        assertEquals("Before\nAfter", (parts[1] as ChatPart.Text).text)
    }

    @Test
    fun `unclosed think block streams as reasoning`() {
        val parts =
            splitChatPart(
                ChatPart.Text("p1", open + "Thinking out loud"),
                holdPartialTag = true,
                unclosedAsText = false,
            )

        val reasoning = parts.single() as ChatPart.Reasoning
        assertEquals("Thinking out loud", reasoning.text)
    }

    @Test
    fun `settled unclosed think block stays visible as text`() {
        val parts = splitChatPart(ChatPart.Text("p1", open + "Reasoning and answer"))

        val text = parts.single() as ChatPart.Text
        assertEquals("p1", text.id)
        assertEquals("Reasoning and answer", text.text)
    }

    @Test
    fun `settled unclosed think block splits reasoning from answer at a blank line`() {
        val part =
            ChatPart.Text(
                "p1",
                open +
                    "\nThe user is asking about Rust. Let me provide a clear answer.\n\n" +
                    "Rust adalah bahasa pemrograman yang fokus ke performa.\n\nBerikut kegunaannya:",
            )

        val parts = splitChatPart(part)

        assertEquals(2, parts.size)
        val reasoning = parts[0] as ChatPart.Reasoning
        assertEquals("The user is asking about Rust. Let me provide a clear answer.", reasoning.text)
        val text = parts[1] as ChatPart.Text
        assertEquals("Rust adalah bahasa pemrograman yang fokus ke performa.\n\nBerikut kegunaannya:", text.text)
    }

    @Test
    fun `unclosed think block without a reasoning signal stays as text`() {
        val part = ChatPart.Text("p1", open + "\nRust is fast.\n\nRust is safe.")

        val parts = splitChatPart(part)

        val text = parts.single() as ChatPart.Text
        assertEquals("Rust is fast.\n\nRust is safe.", text.text)
    }

    @Test
    fun `streaming unclosed think block stays as reasoning until it settles`() {
        val part =
            ChatPart.Text(
                "p1",
                open + "\nThe user is asking about Rust. Let me answer.\n\nRust adalah bahasa pemrograman.",
            )

        val parts = splitChatPart(part, holdPartialTag = true, unclosedAsText = false)

        val reasoning = parts.single() as ChatPart.Reasoning
        assertEquals("The user is asking about Rust. Let me answer.\n\nRust adalah bahasa pemrograman.", reasoning.text)
    }

    @Test
    fun `splits multiple think blocks in order`() {
        val parts = splitChatPart(ChatPart.Text("p1", open + "A" + close + " B " + open + "C" + close))

        assertEquals(listOf("A", "B", "C"), parts.map { it.displayText() })
        assertTrue(parts[0] is ChatPart.Reasoning)
        assertTrue(parts[1] is ChatPart.Text)
        assertTrue(parts[2] is ChatPart.Reasoning)
    }

    @Test
    fun `text without tags is returned unchanged`() {
        val part = ChatPart.Text("p1", "Just a normal reply")
        assertSame(part, splitChatPart(part).single())
    }

    @Test
    fun `streamed partial tag is held back until it completes`() {
        val partial = "hello " + "<thi"
        val held = splitThinkTags(partial, holdPartialTag = true).single() as ThinkSegment.Text
        assertEquals("hello ", held.text)

        val complete = splitThinkTags("hello " + open + "deep", holdPartialTag = true)
        assertEquals(2, complete.size)
        assertEquals("hello ", (complete[0] as ThinkSegment.Text).text)
        assertEquals("deep", (complete[1] as ThinkSegment.Reasoning).text)
    }

    @Test
    fun `title drops think tags`() {
        assertEquals("The visible title", stripThinkTagsFromTitle(open + "The visible title" + close))
        assertEquals("The user is asking", stripThinkTagsFromTitle(open + "The user is asking"))
        assertEquals("plain", stripThinkTagsFromTitle("plain"))
    }

    private fun ChatPart.displayText(): String = when (this) {
        is ChatPart.Text -> text
        is ChatPart.Reasoning -> text
        else -> ""
    }
}
