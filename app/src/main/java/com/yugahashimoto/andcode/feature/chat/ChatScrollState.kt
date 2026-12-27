package com.yugahashimoto.andcode.feature.chat

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState

private const val DEFAULT_BOTTOM_TOLERANCE_PX = 4

/** The most items an animated scroll to the bottom may still have ahead of it, see [ChatListViewport.isNearBottom]. */
private const val MAX_ANIMATED_ITEMS = 3

/**
 * Snapshot of the chat `LazyColumn` geometry needed to tell whether the last item sits completely
 * above the composer or has its bottom edge clipped below the viewport.
 */
internal data class ChatListViewport(
    val totalItemsCount: Int,
    val lastVisibleItemIndex: Int?,
    val lastVisibleItemBottomPx: Int?,
    val viewportEndOffsetPx: Int,
    val afterContentPaddingPx: Int,
) {
    /** Bottom edge of the scrollable content area, excluding bottom `contentPadding`. */
    val contentBottomPx: Int
        get() = viewportEndOffsetPx - afterContentPaddingPx

    /**
     * True when the list is empty, not yet laid out, or the last item's bottom edge sits at or
     * above [contentBottomPx] (within [tolerancePx]).
     *
     * Checking only `lastVisibleItemIndex >= totalItemsCount - 1` misses the common IME case where
     * the last bubble is still partially visible while its lower half is clipped under the composer.
     */
    fun isAtBottom(tolerancePx: Int = DEFAULT_BOTTOM_TOLERANCE_PX): Boolean {
        val lastIndex = lastVisibleItemIndex
        val lastBottom = lastVisibleItemBottomPx
        return when {
            totalItemsCount == 0 -> true
            lastIndex == null || lastBottom == null -> true
            else -> lastIndex >= totalItemsCount - 1 && lastBottom <= contentBottomPx + tolerancePx
        }
    }

    /**
     * True when few enough items lie below the last visible one to animate past them. The list builds
     * every item an animated scroll passes, so from further up the reader would watch the transcript
     * go by: opening a chat of 114 messages took 5 s that way on a Galaxy F41.
     */
    fun isNearBottom(): Boolean {
        val lastVisible = lastVisibleItemIndex ?: return false
        return totalItemsCount - 1 - lastVisible <= MAX_ANIMATED_ITEMS
    }

    /**
     * Pixels the last item extends past [contentBottomPx] when it is already the last visible item.
     * Scrolling forward by this amount brings the item's bottom edge (and `afterContentPadding`)
     * cleanly above the composer.
     */
    fun bottomOverflowPx(): Int {
        val lastIndex = lastVisibleItemIndex
        val lastBottom = lastVisibleItemBottomPx
        return if (totalItemsCount == 0 || lastIndex == null || lastBottom == null || lastIndex < totalItemsCount - 1) {
            0
        } else {
            (lastBottom - contentBottomPx).coerceAtLeast(0)
        }
    }
}

// Keep geometry in the snapshotFlow key. A streaming item can grow while the item count
// and the boolean bottom state both stay unchanged during a scroll.
internal data class ChatScrollSnapshot(
    val viewport: ChatListViewport,
    val lastVisibleSizePx: Int?,
    val viewportHeightPx: Int,
    val scrolling: Boolean,
    val programmatic: Boolean,
    val running: Boolean,
)

internal data class ChatScrollDecision(
    val anchor: ChatScrollAnchor,
    val shouldScroll: Boolean,
    val animate: Boolean,
)

/**
 * Tracks whether the transcript should stay pinned to the bottom across keyboard resizes and new
 * messages without fighting manual upward scrolls.
 *
 * When the keyboard opens, the `LazyColumn` viewport shrinks on the same frame before any scroll
 * runs, which makes `isAtBottom` flip to `false` even though the user never scrolled up. Keeping
 * [stickToBottom] separate from live `isAtBottom` lets layout shrinks auto-scroll back to the
 * bottom while a user drag upward still detaches.
 */
internal data class ChatScrollAnchor(
    val stickToBottom: Boolean = true,
    val lastViewportHeightPx: Int = 0,
    val lastTotalItemsCount: Int = 0,
) {
    fun onUserScrollChanged(
        isUserScrolling: Boolean,
        isAtBottom: Boolean,
    ): ChatScrollAnchor =
        when {
            isAtBottom -> copy(stickToBottom = true)
            isUserScrolling -> copy(stickToBottom = false)
            else -> this
        }

    fun onLayoutChanged(
        viewportHeightPx: Int,
        totalItemsCount: Int,
        isAtBottom: Boolean,
        isRunning: Boolean = false,
    ): ChatScrollDecision {
        val viewportShrank = lastViewportHeightPx > 0 && viewportHeightPx in 1 until lastViewportHeightPx
        val itemsGrew = totalItemsCount > lastTotalItemsCount
        val shouldScroll = stickToBottom && totalItemsCount > 0 && (viewportShrank || itemsGrew || !isAtBottom)
        val updated =
            copy(
                lastViewportHeightPx = if (viewportHeightPx > 0) viewportHeightPx else lastViewportHeightPx,
                lastTotalItemsCount = totalItemsCount,
            )
        // A fixed-distance animation can fall behind a growing reply. Only animate new
        // items outside an active turn, and correct any remaining overflow immediately.
        return ChatScrollDecision(
            anchor = updated,
            shouldScroll = shouldScroll,
            animate = !viewportShrank && itemsGrew && !isRunning,
        )
    }
}

internal fun LazyListLayoutInfo.toChatListViewport(): ChatListViewport {
    val lastVisible = visibleItemsInfo.lastOrNull()
    return ChatListViewport(
        totalItemsCount = totalItemsCount,
        lastVisibleItemIndex = lastVisible?.index,
        lastVisibleItemBottomPx = lastVisible?.let { it.offset + it.size },
        viewportEndOffsetPx = viewportEndOffset,
        afterContentPaddingPx = afterContentPadding,
    )
}

/**
 * Scrolls to the bottom edge of the very last item in the `LazyColumn` (including trailing status
 * items like processing/thinking/error), not just the top of that item. [animate] only applies near
 * the bottom; from further up it jumps, as when a chat opens or the reader returns from old messages.
 */
internal suspend fun LazyListState.scrollToBottomOfList(animate: Boolean) {
    val totalItems = layoutInfo.totalItemsCount
    if (totalItems <= 0) return
    val lastIndex = totalItems - 1
    val before = layoutInfo.toChatListViewport()
    val animated = animate && before.isNearBottom()
    if (before.lastVisibleItemIndex == null || before.lastVisibleItemIndex < lastIndex) {
        if (animated) {
            animateScrollToItem(lastIndex)
        } else {
            scrollToItem(lastIndex)
        }
    }
    val overflow = layoutInfo.toChatListViewport().bottomOverflowPx()
    if (overflow > 0) {
        if (animated) {
            animateScrollBy(overflow.toFloat())
        } else {
            scrollBy(overflow.toFloat())
        }
    }
}
