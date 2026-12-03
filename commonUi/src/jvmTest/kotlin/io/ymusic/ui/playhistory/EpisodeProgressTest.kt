package io.ymusic.ui.playhistory

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ymusic.player.PlayableItem
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class EpisodeProgressTest {
    @Test
    fun episodes_keep_independent_positions_and_completed_episodes_restart() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            PlayHistorySchema.create(driver)
            val initial = PlayAgainStore(driver)
            initial.saveEpisodePosition("first", 12_000, 180_000)
            initial.saveEpisodePosition("second", 62_000, 180_000)
            initial.saveEpisodePosition("finished", 179_600, 180_000)

            val reopened = PlayAgainStore(driver)
            assertEquals(12_000L, reopened.episodePosition("first"))
            assertEquals(62_000L, reopened.episodePosition("second"))
            assertEquals(0L, reopened.episodePosition("finished"))
        } finally {
            driver.close()
        }
    }

    @Test
    fun upgrading_keeps_the_previous_queue_resume_position() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            PlayHistorySchema.create(driver)
            driver.execute(null, "DROP TABLE episode_progress", 0)
            val store = PlayAgainStore(driver)
            val episode = PlayableItem.YtMedia("legacy-video")
            store.save(
                PlayAgainSession(
                    queueId = "legacy-queue",
                    title = "Legacy episode",
                    subtitle = null,
                    thumbnailUrl = null,
                    queueIndex = 0,
                    queueSize = 1,
                    positionMs = 42_000L,
                    durationMs = 100_000L,
                    stripStart = 0,
                    stripThumbs = emptyList(),
                ),
                listOf(episode),
            )

            PlayHistorySchema.migrate(driver, 5L, 6L)
            assertEquals(42_000L, store.episodePosition(episode.videoId))
            store.saveEpisodePosition(episode.videoId, 52_000L, 100_000L)
            assertEquals(52_000L, store.episodePosition(episode.videoId))
        } finally {
            driver.close()
        }
    }
}
