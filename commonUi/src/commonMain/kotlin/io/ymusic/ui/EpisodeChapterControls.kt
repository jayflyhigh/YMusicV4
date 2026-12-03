package io.ymusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.ymusic.dynamicengine.yt.YtChapter
import io.ymusic.player.PlayableItem
import io.ymusic.ui.resources.Res
import io.ymusic.ui.resources.podcast_chapters
import io.ymusic.ui.resources.podcast_next_chapter
import io.ymusic.ui.resources.podcast_previous_chapter
import org.jetbrains.compose.resources.stringResource

private val chapterLine = Regex("""^\s*(?:[-•]\s*)?\[?((?:\d{1,3}:)?\d{1,3}:\d{2})\]?\s+[-–—:|]?\s*(\S.*)$""")

private fun descriptionChapters(description: String?): List<YtChapter> {
    val timestamps = description.orEmpty().lineSequence().mapNotNull { line ->
        val match = chapterLine.matchEntire(line) ?: return@mapNotNull null
        val parts = match.groupValues[1].split(':').map(String::toLong)
        if (parts.last() >= 60 || parts.size == 3 && parts[1] >= 60) return@mapNotNull null
        YtChapter(parts.fold(0L) { total, part -> total * 60 + part } * 1000, match.groupValues[2].trim())
    }.toList()
    return timestamps.takeIf { list ->
        list.size >= 2 && list.zipWithNext().all { (first, next) -> first.startMs < next.startMs }
    }.orEmpty()
}

@Composable
internal fun playingEpisodeChapters(item: PlayableItem?, durationMs: Long): List<YtChapter> {
    val video = item as? PlayableItem.YtMedia ?: return emptyList()
    if (video.live) return emptyList()
    val details = LocalPlayingVideoDetails.current?.takeIf { it.first == video.videoId }?.second
    val chapters = remember(details) {
        details?.chapters.orEmpty().filter { it.startMs >= 0 && it.title.isNotBlank() }
            .distinctBy { it.startMs }.sortedBy { it.startMs }
            .ifEmpty { descriptionChapters(details?.description) }
    }
    return remember(chapters, durationMs) { chapters.filter { durationMs <= 0 || it.startMs < durationMs } }
}

@Composable
internal fun EpisodeChapterControls(
    player: io.ymusic.player.Player,
    available: List<YtChapter>,
    positionMs: Long,
    tint: Color,
    onShowChapters: () -> Unit,
) {
    if (available.isEmpty()) return
    val index = available.indexOfLast { it.startMs <= positionMs }
    val previous = when {
        index < 0 -> null
        positionMs - available[index].startMs > 3_000 -> available[index].startMs
        else -> available.getOrNull(index - 1)?.startMs
    }
    val next = available.getOrNull(index + 1)?.startMs
    val buttonColors = ButtonDefaults.textButtonColors(contentColor = tint, disabledContentColor = tint.copy(alpha = 0.45f))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        TextButton(colors = buttonColors, enabled = previous != null, onClick = { previous?.let(player::seekTo) }) {
            Text(stringResource(Res.string.podcast_previous_chapter))
        }
        TextButton(colors = buttonColors, onClick = onShowChapters) { Text(stringResource(Res.string.podcast_chapters)) }
        TextButton(colors = buttonColors, enabled = next != null, onClick = { next?.let(player::seekTo) }) {
            Text(stringResource(Res.string.podcast_next_chapter))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpisodeChaptersSheet(
    chapters: List<YtChapter>,
    currentIndex: Int,
    durationMs: Long,
    onDismiss: () -> Unit,
    onChoose: (YtChapter) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 1).coerceAtLeast(0))
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Text(
            stringResource(Res.string.podcast_chapters),
            Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 440.dp),
            state = listState,
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            itemsIndexed(chapters, key = { _, chapter -> chapter.startMs }) { index, chapter ->
                val active = index == currentIndex
                val foreground = if (active) colors.onSecondaryContainer else colors.onSurface
                ListItem(
                    headlineContent = { Text(chapter.title) },
                    trailingContent = {
                        val endMs = chapters.getOrNull(index + 1)?.startMs ?: durationMs
                        if (endMs > chapter.startMs) Text(formatMillis(endMs - chapter.startMs))
                    },
                    leadingContent = { Text(formatMillis(chapter.startMs), style = MaterialTheme.typography.labelMedium) },
                    colors = ListItemDefaults.colors(
                        containerColor = if (active) colors.secondaryContainer else Color.Transparent,
                        headlineColor = foreground,
                        leadingIconColor = foreground,
                    ),
                    modifier = Modifier.clickable { onChoose(chapter) }.semantics { selected = active },
                )
            }
        }
    }
}
