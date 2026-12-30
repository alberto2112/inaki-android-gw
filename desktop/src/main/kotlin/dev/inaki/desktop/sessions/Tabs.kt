package dev.inaki.desktop.sessions

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.inaki.desktop.resources.Res
import dev.inaki.desktop.resources.tab_move_left
import dev.inaki.desktop.resources.tab_move_right
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource

/** One of the lists the sessions are in while they are grouped by their server or their agent. */
internal class Tab<K>(val id: K, val name: String, val unread: Boolean, val count: Int)

/** The [tabs] there are, if any, in the person's order: they are dragged to another place, or moved with the right button. */
@Composable
internal fun <K : Any> Tabs(tabs: List<Tab<K>>, chosen: K?, onSelect: (K) -> Unit, onMove: (K, Int) -> Unit, icon: (@Composable (Tab<K>) -> Unit)? = null) {
    if (tabs.isEmpty()) return
    val left = stringResource(Res.string.tab_move_left)
    val right = stringResource(Res.string.tab_move_right)
    val scroll = rememberScrollState()
    val drag = remember { TabDrag<K>(scroll) }
    val ids = tabs.map { it.id }
    // The order just given shows at once: keeping it takes a moment, and then it is the one of the tabs.
    LaunchedEffect(ids) { drag.dropped = null }
    val order = drag.dropped?.takeIf { it.toSet() == ids.toSet() } ?: ids
    drag.order = order
    val named = tabs.associateBy { it.id }
    // Until one is chosen the first is on screen, so another one put first would take its place.
    val move = { id: K, to: Int ->
        chosen?.let(onSelect)
        onMove(id, to)
    }
    Column {
        Row(
            Modifier.fillMaxWidth().testTag("tabs").dragsTabs(drag, move).horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(GAP),
        ) {
            order.forEachIndexed { i, id -> key(id) {
                val tab = named.getValue(id)
                val sight = remember { BringIntoViewRequester() }
                // Chosen from elsewhere, or moved, it may be out of sight.
                if (id == chosen) LaunchedEffect(i) { sight.bringIntoView() }
                val moves = {
                    listOfNotNull(
                        if (i > 0) ContextMenuItem(left) { move(id, i - 1) } else null,
                        if (i < order.lastIndex) ContextMenuItem(right) { move(id, i + 1) } else null,
                    )
                }
                Box(Modifier.bringIntoViewRequester(sight).movedBy(drag, id)) {
                    ContextMenuArea(moves) {
                        FilterChip(
                            id == chosen,
                            onClick = { onSelect(id) },
                            modifier = Modifier.widthIn(max = TAB_MOST),
                            label = { Text(tab.name, fontWeight = if (tab.unread) FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = icon?.let { { it(tab) } },
                            trailingIcon = if (tab.count > 0) ({ Count(tab.count) }) else null,
                        )
                    }
                }
            } }
        }
        // A mouse without a sideways wheel moves them with this, which also says that there are more.
        if (scroll.maxValue in 1..<Int.MAX_VALUE) HorizontalScrollbar(rememberScrollbarAdapter(scroll), Modifier.fillMaxWidth().padding(top = 2.dp))
    }
    ScrollAtTheEnds(drag, scroll)
}

/** The tab that is held, if any, and where it would go. Everything is measured in pixels along the line of tabs. */
private class TabDrag<K : Any>(private val scroll: ScrollState) {
    class Place(val left: Float, val width: Float) {
        val center get() = left + width / 2
    }

    /** Where each tab is while none is held. */
    val places = mutableStateMapOf<K, Place>()
    var order by mutableStateOf<List<K>>(emptyList())

    /** The order the last one dropped left, until it is the one of the tabs. */
    var dropped by mutableStateOf<List<K>?>(null)
    var held by mutableStateOf<K?>(null)
        private set

    /** The mouse, in what is seen of the line. */
    var pointer by mutableFloatStateOf(0f)

    /** Where in the line the tab was taken. */
    private var taken = 0f

    fun at(x: Float): K? = (x + scroll.value).let { there -> order.firstOrNull { id -> places[id]?.let { there in it.left..it.left + it.width } == true } }

    fun start(id: K, x: Float) {
        taken = x + scroll.value
        pointer = x
        held = id
    }

    fun end() {
        held = null
    }

    /** How far the held one is from its place, without leaving the line. */
    val offset: Float
        get() {
            val place = places[held ?: return 0f] ?: return 0f
            val end = order.mapNotNull(places::get).maxOf { it.left + it.width }
            return (pointer + scroll.value - taken).coerceIn(-place.left, end - place.left - place.width)
        }

    /** The place in the order the held one would take: after the ones whose middle it has passed. */
    val target: Int
        get() {
            val place = places[held ?: return -1] ?: return -1
            val from = order.indexOf(held)
            val by = offset
            return order.withIndex().count { (i, id) ->
                val other = places[id] ?: return@count false
                if (i == from) false
                // By its edge and not its middle: a long one would never get past a short one at the end.
                else if (i > from) place.left + place.width + by > other.center
                else place.left + by > other.center
            }
        }

    /** What the tab [id] moves aside, with the [gap] between them, for the held one to fit. */
    fun aside(id: K, gap: Float): Float {
        val held = held ?: return 0f
        if (id == held) return 0f
        val room = (places[held] ?: return 0f).width + gap
        val from = order.indexOf(held)
        val i = order.indexOf(id)
        return when (i) {
            in from + 1..target -> -room
            in target..<from -> room
            else -> 0f
        }
    }
}

/** Where the tab [id] is drawn while one is held: under the mouse if it is that one, or making room for it. */
@Composable
private fun <K : Any> Modifier.movedBy(drag: TabDrag<K>, id: K): Modifier {
    val gap = with(LocalDensity.current) { GAP.toPx() }
    val isHeld = drag.held == id
    // Once it is let go each one is already in its place: nothing is left to move.
    val aside by animateFloatAsState(drag.aside(id, gap), if (drag.held == null) snap() else spring())
    return onPlaced { drag.places[id] = TabDrag.Place(it.positionInParent().x, it.size.width.toFloat()) }
        .zIndex(if (isHeld) 1f else 0f)
        .graphicsLayer {
            translationX = if (isHeld) drag.offset else aside
            if (isHeld) alpha = HELD_ALPHA
        }
}

/**
 * Drags the tabs of the line this is around, with the mouse. It sees the mouse before the tabs do,
 * so that letting one go does not choose it.
 */
@Composable
private fun <K : Any> Modifier.dragsTabs(drag: TabDrag<K>, onMove: (K, Int) -> Unit): Modifier {
    val move by rememberUpdatedState(onMove)
    return pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val id = drag.at(down.position.x) ?: return@awaitEachGesture
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    val holding = drag.held != null
                    if (!change.pressed) {
                        if (holding) {
                            change.consume()
                            val to = drag.target
                            if (to >= 0 && to != drag.order.indexOf(id)) {
                                drag.dropped = drag.order.toMutableList().apply { add(to, removeAt(indexOf(id))) }
                                move(id, to)
                            }
                        }
                        break
                    }
                    if (!holding && abs(change.position.x - down.position.x) < STARTS_AT.toPx()) continue
                    change.consume()
                    if (!holding) drag.start(id, down.position.x)
                    drag.pointer = change.position.x
                }
            } finally {
                drag.end()
            }
        }
    }
}

/** With a tab held at one of the ends of what is seen, the line moves to show the rest. */
@Composable
private fun ScrollAtTheEnds(drag: TabDrag<*>, scroll: ScrollState) {
    val density = LocalDensity.current
    LaunchedEffect(drag, density) {
        val end = with(density) { END.toPx() }
        val step = with(density) { STEP.toPx() }
        snapshotFlow {
            when {
                drag.held == null -> 0f
                drag.pointer < end -> -step
                drag.pointer > scroll.viewportSize - end -> step
                else -> 0f
            }
        }.collectLatest { by ->
            while (by < 0 && scroll.canScrollBackward || by > 0 && scroll.canScrollForward) {
                withFrameNanos { }
                scroll.scrollBy(by)
            }
        }
    }
}

private val GAP = 8.dp

/** A longer name is cut: it is not to take the place of the others. */
private val TAB_MOST = 220.dp

/** How far the mouse goes before it is a drag: a click that shakes is still a click. */
private val STARTS_AT = 8.dp

/** How near an end of the line the held tab moves it, and how much in each frame. */
private val END = 32.dp
private val STEP = 6.dp

private const val HELD_ALPHA = 0.85f
