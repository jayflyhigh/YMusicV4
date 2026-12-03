package io.ymusic.ui

import io.ymusic.dynamicengine.yt.YtFeedItem
import io.ymusic.dynamicengine.yt.YtThumb
import io.ymusic.settings.SettingsStore
import io.ymusic.settings.StringSetSetting
import io.ymusic.settings.flow
import io.ymusic.settings.put
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import projectcommon.json.stringOrNull

internal enum class EpisodeMark(val setting: StringSetSetting) {
    Starred(StringSetSetting("podcasts.starred")),
    ListenLater(StringSetSetting("podcasts.listenLater")),
    Finished(StringSetSetting("podcasts.finished")),
    Archived(StringSetSetting("podcasts.archived")),
}

internal class LocalPodcasts(private val settings: SettingsStore) {
    private val key = StringSetSetting("podcasts.localFollows")
    private val pinnedKey = StringSetSetting("podcasts.pinned")
    private val writes = Mutex()
    val records = settings.flow(key)
    val pinned = settings.flow(pinnedKey)

    suspend fun togglePin(id: String) = writes.withLock {
        val current = pinned.value
        settings.put(pinnedKey, if (id in current) current - id else current + id)
    }

    fun episodes(mark: EpisodeMark) = settings.flow(mark.setting)

    fun episodeItems(records: Set<String>): List<YtFeedItem> = records.mapNotNull { record ->
        val data = Json.parseToJsonElement(record).jsonObject
        val id = data.stringOrNull("id") ?: return@mapNotNull null
        val show = data.stringOrNull("show")
        YtFeedItem(
            kind = YtFeedItem.KIND_VIDEO,
            id = id,
            title = data.stringOrNull("title") ?: id,
            channelTitle = show,
            subtitleLine1 = show,
            duration = data.stringOrNull("duration"),
            channelUrl = data.stringOrNull("channelUrl"),
            publicationDate = data.stringOrNull("publicationDate"),
            thumbs = listOfNotNull(data.stringOrNull("artwork")?.let { YtThumb(it) }),
        )
    }

    suspend fun toggle(mark: EpisodeMark, episode: YtFeedItem) = writes.withLock {
        val current = episodes(mark).value
        val remaining = current.filterNot { recordId(it) == episode.id }.toSet()
        val updated = if (remaining.size == current.size) remaining + encodeEpisode(episode) else remaining
        settings.put(mark.setting, updated)
    }

    suspend fun finish(episode: YtFeedItem) = writes.withLock {
        val setting = EpisodeMark.Finished.setting
        val current = settings.flow(setting).value
        if (current.none { recordId(it) == episode.id }) settings.put(setting, current + encodeEpisode(episode))
    }

    private fun encodeEpisode(item: YtFeedItem): String = buildJsonObject {
        put("id", item.id)
        put("title", item.title)
        item.channelTitle?.let { put("show", it) }
        item.duration?.let { put("duration", it) }
        item.channelUrl?.let { put("channelUrl", it) }
        item.publicationDate?.let { put("publicationDate", it) }
        item.thumbs.lastOrNull()?.let { put("artwork", it.url) }
    }.toString()

    private fun recordId(record: String): String? = Json.parseToJsonElement(record).jsonObject.stringOrNull("id")

    fun shows(records: Set<String>): List<YtFeedItem> = records.mapNotNull { record ->
        val data = Json.parseToJsonElement(record).jsonObject
        val id = data.stringOrNull("id") ?: return@mapNotNull null
        YtFeedItem(
            kind = YtFeedItem.KIND_CHANNEL,
            id = id,
            title = data.stringOrNull("title") ?: id,
            channelId = id,
            url = "/channel/$id",
            thumbs = listOfNotNull(data.stringOrNull("artwork")?.let { YtThumb(it) }),
        )
    }

    suspend fun toggle(channel: YtFeedItem) = writes.withLock {
        val current = records.value
        val remaining = current.filterNot { recordId(it) == channel.id }.toSet()
        val updated = if (remaining.size != current.size) {
            remaining
        } else {
            remaining + buildJsonObject {
                put("id", channel.id)
                put("title", channel.title)
                channel.thumbs.lastOrNull()?.let { put("artwork", it.url) }
            }.toString()
        }
        settings.put(key, updated)
    }
}
