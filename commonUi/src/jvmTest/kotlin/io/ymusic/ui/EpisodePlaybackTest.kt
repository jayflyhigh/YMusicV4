package io.ymusic.ui

import io.ymusic.dynamicengine.DynamicEngineManager
import io.ymusic.dynamicengine.embeddedEngineJsSource
import io.ymusic.dynamicengine.yt.YtFeedItem
import io.ymusic.player.PlayableItem
import io.ymusic.player.QueueState
import io.ymusic.settings.InMemorySettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EpisodePlaybackTest {
    @Test
    fun existing_episode_metadata_refresh_does_not_cancel_the_next_episode_tap() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val client = CannedHttp { request, _ -> textResponse(request, "{}", "application/json") }
        val engines = DynamicEngineManager(client, appVersion = 1, jsSource = embeddedEngineJsSource())
        try {
            val player = StubPlayer()
            val previous = PlayableItem.YtMedia("previous")
            player.queueState.value = QueueState(items = listOf(previous), currentIndex = 0, queueId = "active")
            val graph = AppGraph(settings = InMemorySettingsStore(), engines = engines, player = player, playerSurface = {})
            val coordinator = PlaybackCoordinator(graph, this)
            coordinator.playEpisode(YtFeedItem(kind = YtFeedItem.KIND_VIDEO, id = "next", title = "Next episode"))
            player.queueState.value = player.queueState.value.copy(items = listOf(previous.copy(title = "Resolved title")))
            runCurrent()

            assertEquals("next", player.lastQueue?.singleOrNull()?.videoId)
            assertTrue(graph.pip.nowPlayingOpen.value)
        } finally {
            engines.close()
            Dispatchers.resetMain()
        }
    }
}
