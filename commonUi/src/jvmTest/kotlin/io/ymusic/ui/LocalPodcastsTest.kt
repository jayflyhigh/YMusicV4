package io.ymusic.ui

import io.ymusic.dynamicengine.yt.YtFeedItem
import io.ymusic.dynamicengine.yt.YtThumb
import io.ymusic.settings.InMemorySettingsStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalPodcastsTest {
    @Test
    fun archived_episode_can_be_restored_without_losing_other_marks() = runTest {
        val settings = InMemorySettingsStore()
        val initial = LocalPodcasts(settings)
        val episode = YtFeedItem(
            kind = YtFeedItem.KIND_VIDEO,
            id = "episode",
            title = "Episode",
            channelTitle = "Podcast",
            channelUrl = "/channel/podcast",
            duration = "31:40",
            thumbs = listOf(YtThumb("https://example.com/thumbnail.jpg")),
            publicationDate = "2025-01-22",
        )
        initial.toggle(EpisodeMark.Starred, episode)
        initial.toggle(EpisodeMark.Archived, episode)

        val reopened = LocalPodcasts(settings)
        val archived = reopened.episodeItems(reopened.episodes(EpisodeMark.Archived).value).single()
        assertEquals(episode.id, archived.id)
        assertEquals(episode.publicationDate, archived.publicationDate)
        assertEquals(episode.channelUrl, archived.channelUrl)
        assertEquals(episode.thumbs, archived.thumbs)

        reopened.toggle(EpisodeMark.Archived, archived)
        assertTrue(reopened.episodes(EpisodeMark.Archived).value.isEmpty())
        assertEquals(episode.id, reopened.episodeItems(reopened.episodes(EpisodeMark.Starred).value).single().id)
    }
}
