package io.ymusic.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.ymusic.dynamicengine.yt.YtFeedItem
import io.ymusic.ui.resources.Res
import io.ymusic.ui.resources.dialog_cancel
import io.ymusic.ui.resources.podcast_channel_empty
import io.ymusic.ui.resources.podcast_channel_loading
import io.ymusic.ui.resources.podcast_channel_shuffle
import io.ymusic.ui.resources.podcast_channel_years
import io.ymusic.ui.resources.podcast_channel_years_missing
import io.ymusic.ui.resources.retry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ChannelShuffle(
    session: ChannelSession,
    coordinator: PlaybackCoordinator,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val emptyMessage = stringResource(Res.string.podcast_channel_empty)
    var busy by remember(session) { mutableStateOf(false) }
    var menu by remember(session) { mutableStateOf(false) }
    val index = session.shuffleIndex
    val years by index.years.collectAsStateWithLifecycle()

    fun play(videos: List<YtFeedItem>, year: Int? = null) {
        if (videos.isEmpty()) {
            snackbar(emptyMessage)
            return
        }
        val current = coordinator.downloadable(coordinator.player.queue.value.currentItem)?.id
        val eligible = videos.indices.filter { videos[it].id != current }
        val complete = if (year == null) index.uploads.value.finished else index.years.value.finished
        val source = if (complete) null else index.queueSource(videos, year)
        coordinator.playAll(videos, startIndex = eligible.randomOrNull() ?: 0, shuffle = true, source = source)
        if (source != null) coordinator.player.queue.value.queueId?.let { index.retainWhilePlaying(it, year) }
    }

    fun loadYears() {
        menu = true
        index.prepareYears(scanAll = true)
    }

    Surface(
        modifier = modifier.size(56.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp,
    ) {
        Box(
            Modifier.combinedClickable(
                enabled = !busy,
                role = Role.Button,
                onLongClickLabel = stringResource(Res.string.podcast_channel_years),
                onLongClick = { loadYears() },
                onClick = {
                    busy = true
                    scope.launch {
                        try {
                            index.prepareUploads()
                            val page = index.uploads.first { it.items.isNotEmpty() || it.finished || it.error != null }
                            play(page.items)
                        } finally {
                            busy = false
                        }
                    }
                },
            ),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.Shuffle, stringResource(Res.string.podcast_channel_shuffle))
        }
    }
    if (menu) {
        AlertDialog(
            onDismissRequest = { menu = false },
            title = { Text(stringResource(Res.string.podcast_channel_years)) },
            text = {
                val options = years.groups
                when {
                    options.isNotEmpty() -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(options.keys.sortedDescending(), key = { it }) { year ->
                            TextButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    menu = false
                                    play(index.years.value.groups[year].orEmpty(), year)
                                },
                            ) { Text(year.toString()) }
                        }
                        if (years.loading) item { Text(stringResource(Res.string.podcast_channel_loading)) }
                        if (years.error != null) item {
                            TextButton(onClick = { loadYears() }) { Text(stringResource(Res.string.retry)) }
                        }
                    }
                    years.loading -> Text(stringResource(Res.string.podcast_channel_loading))
                    years.error != null -> TextButton(onClick = { loadYears() }) { Text(stringResource(Res.string.retry)) }
                    else -> Text(stringResource(Res.string.podcast_channel_years_missing))
                }
            },
            confirmButton = {
                TextButton(onClick = { menu = false }) { Text(stringResource(Res.string.dialog_cancel)) }
            },
        )
    }
}
