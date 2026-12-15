package app.greekreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.greekreader.data.EnglishPassage
import app.greekreader.data.Translation
import app.greekreader.platform.PlatformBackHandler

/** Room for the reader's title bar above the panel, when it sits at the side. */
private val TOP_BAR = 64.dp

/** The panel's width when it sits at the right of a window this wide (the Mac), or null: it sits at the bottom. */
fun englishSideWidth(maxWidth: Dp): Dp? =
    if (maxWidth >= 840.dp) (maxWidth * 0.4f).coerceIn(340.dp, 560.dp) else null

/**
 * The English beside the Greek, for reference (the reader's EN button). It follows the passage on the reading line
 * and never covers the text's top: a panel over the bottom of the screen on the phone (drag the handle to resize,
 * far down closes), at the right on a wide window (the Mac), where the reader narrows its column to make room.
 * The Greek stays the text; the English is a crib.
 *
 * [english] null = this passage has none (or the book is still loading, [loading]); [covers] = the Greek
 * passages the English shown covers ("1.33–1.67"), since Homer's English comes 30-40 lines at a time.
 */
@Composable
fun EnglishPanel(
    versions: List<Translation>,
    chosen: Translation,
    english: EnglishPassage?,
    covers: String?,
    loading: Boolean,
    fontSize: Float,
    onChoose: (Translation) -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(onDismiss)
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sideWidth = englishSideWidth(maxWidth)
        val side = sideWidth != null
        val full = maxHeight
        var share by remember { mutableFloatStateOf(0.4f) }
        val density = LocalDensity.current
        val mod = if (side) {
            Modifier.align(Alignment.CenterEnd).padding(top = TOP_BAR).width(sideWidth!!).fillMaxHeight()
        } else {
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(full * share)
        }
        Surface(
            mod,
            shape = if (side) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            color = colors.surfaceContainerLow,
            tonalElevation = 2.dp,
            shadowElevation = if (side) 8.dp else 12.dp,
        ) {
            Column(
                Modifier.fillMaxSize().padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // The title line (and on the phone the handle): drag to resize.
                Column(
                    if (side) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { dy ->
                            share = (share - with(density) { dy.toDp() } / full).coerceIn(0.12f, 0.9f)
                        },
                        onDragStopped = { if (share < 0.2f) { share = 0.4f; onDismiss() } },
                    ),
                ) {
                    if (!side) {
                        Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), Alignment.Center) {
                            Box(Modifier.width(40.dp).height(4.dp).background(colors.outlineVariant, RoundedCornerShape(2.dp)))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            listOfNotNull("ENGLISH", covers).joinToString("  ·  "),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close the English") }
                    }
                }
                if (versions.size > 1) {
                    // One row, scrolled sideways when it doesn't fit (Thucydides has four), so the text keeps the room.
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        versions.forEach { v ->
                            FilterChip(
                                selected = v.id == chosen.id,
                                onClick = { if (v.id != chosen.id) onChoose(v) },
                                label = { Text(v.shortLabel) },
                            )
                        }
                    }
                }

                val scroll = rememberScrollState()
                LaunchedEffect(english?.from, chosen.id) { scroll.scrollTo(0) }
                Box(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(end = 8.dp)) {
                    when {
                        english != null -> SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                english.text.split('\n').filter { it.isNotBlank() }.forEach { para ->
                                    Text(
                                        para,
                                        fontSize = (fontSize * 0.8f).coerceIn(13f, 26f).sp,
                                        lineHeight = (fontSize * 0.8f * 1.45f).coerceIn(18f, 38f).sp,
                                    )
                                }
                            }
                        }
                        loading -> Unit
                        else -> Text(
                            "No English for this passage in this translation.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Text(chosen.credit, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
