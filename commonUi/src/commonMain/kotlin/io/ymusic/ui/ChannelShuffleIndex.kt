package io.ymusic.ui

import io.ymusic.dynamicengine.yt.YtFeedItem
import io.ymusic.dynamicengine.yt.extractVideoDetails
import io.ymusic.player.QueueSource
import kmpcommon.log.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import projectcommon.error.runSuspendCatching
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

internal class ChannelShuffleIndex(
    private val graph: AppGraph,
    private val scope: CoroutineScope,
    private val log: Logger?,
    private val fetchUploads: suspend (publish: (List<YtFeedItem>) -> Unit) -> Unit,
) {
    data class Uploads(
        val items: List<YtFeedItem> = emptyList(),
        val finished: Boolean = false,
        val error: Throwable? = null,
    )

    data class Years(
        val groups: Map<Int, List<YtFeedItem>> = emptyMap(),
        val loading: Boolean = false,
        val finished: Boolean = false,
        val error: Throwable? = null,
    )

    private val videos = linkedMapOf<String, YtFeedItem>()
    private val checkedDates = mutableSetOf<String>()
    private val _uploads = MutableStateFlow(Uploads())
    val uploads = _uploads.asStateFlow()
    private val _years = MutableStateFlow(Years())
    val years = _years.asStateFlow()
    private var uploadJob: Job? = null
    private var yearJob: Job? = null
    private var retainedQueue: Job? = null
    private var fullYears = false
    private var closed = false

    fun acceptUploads(items: List<YtFeedItem>) {
        var changed = false
        for (item in items) {
            val previous = videos[item.id]
            if (previous == null || previous.publicationDate == null && item.publicationDate != null) {
                videos[item.id] = item
                changed = true
            }
            val year = if (item.id !in checkedDates) yearIn(item.publicationDate) else null
            if (year != null) {
                checkedDates.add(item.id)
                addYear(year, item)
            }
        }
        if (changed) _uploads.value = _uploads.value.copy(items = videos.values.toList())
    }

    fun prepareUploads() {
        if (uploadJob?.isActive == true || uploads.value.finished) return
        _uploads.value = uploads.value.copy(error = null)
        uploadJob = scope.launch {
            runSuspendCatching { fetchUploads(::acceptUploads) }
                .onSuccess { _uploads.value = uploads.value.copy(finished = true) }
                .onFailure {
                    log?.log(Logger.Level.WARN, "channel upload index failed", it)
                    _uploads.value = uploads.value.copy(error = it)
                }
        }
    }

    fun prepareYears(scanAll: Boolean = false) {
        if (scanAll) fullYears = true
        if (yearJob?.isActive == true || years.value.finished || !fullYears && checkedDates.size >= WARM_DATES) return
        prepareUploads()
        _years.value = years.value.copy(loading = true, error = null)
        yearJob = scope.launch {
            try {
                while (fullYears || checkedDates.size < WARM_DATES) {
                    val current = uploads.first { page ->
                        page.finished || page.error != null || page.items.any { it.id !in checkedDates }
                    }
                    val pending = current.items.asSequence().filter { it.id !in checkedDates }
                        .take(if (fullYears) DATE_WORKERS else minOf(DATE_WORKERS, WARM_DATES - checkedDates.size))
                        .toList()
                    if (pending.isEmpty()) {
                        _years.value = years.value.copy(finished = current.finished, error = current.error)
                        break
                    }
                    coroutineScope {
                        pending.map { item ->
                            async {
                                runSuspendCatching { graph.engines.extractVideoDetails(item.id, log).publicationDate }
                                    .onSuccess { date ->
                                        if (item.id !in checkedDates) yearIn(date)?.let { addYear(it, item) }
                                    }
                                    .onFailure { log?.log(Logger.Level.WARN, "video publication date unavailable", it) }
                                checkedDates.add(item.id)
                            }
                        }.awaitAll()
                    }
                }
            } finally {
                _years.value = years.value.copy(loading = false)
            }
        }
    }

    private fun addYear(year: Int, item: YtFeedItem) {
        val current = years.value
        val dated = current.groups[year].orEmpty()
        if (dated.none { it.id == item.id }) {
            _years.value = current.copy(groups = current.groups + (year to (dated + item)))
        }
    }

    fun queueSource(initial: List<YtFeedItem>, year: Int?): QueueSource = object : QueueSource {
        private val delivered = initial.mapTo(mutableSetOf()) { it.id }
        override val totalCount: Int?
            get() = if (year == null) uploads.value.takeIf { it.finished }?.items?.size
            else years.value.takeIf { it.finished }?.groups?.get(year)?.size

        override suspend fun loadMore(): QueueSource.Page {
            val items: List<YtFeedItem>
            val finished: Boolean
            val error: Throwable?
            if (year == null) {
                prepareUploads()
                val page = uploads.first { state -> state.finished || state.error != null || state.items.any { it.id !in delivered } }
                items = page.items
                finished = page.finished
                error = page.error
            } else {
                prepareYears(scanAll = true)
                val page = years.first { state ->
                    state.finished || state.error != null || state.groups[year].orEmpty().any { it.id !in delivered }
                }
                items = page.groups[year].orEmpty()
                finished = page.finished
                error = page.error
            }
            val added = items.filter { delivered.add(it.id) }
            if (added.isEmpty() && error != null) throw error
            return QueueSource.Page(added.map { it.toYtMedia() }, hasMore = !finished)
        }
    }

    fun retainWhilePlaying(queueId: String, year: Int?) {
        retainedQueue?.cancel()
        retainedQueue = scope.launch {
            val updates: Flow<*> = if (year == null) uploads else years
            val load = launch {
                updates.collect {
                    val queue = graph.player.queue.value
                    if (queue.queueId == queueId && queue.more?.let { it.hasMore && it.error == null } == true) {
                        graph.player.loadMore()
                    }
                }
            }
            graph.player.queue.first { it.queueId != queueId || it.more?.hasMore != true }
            load.cancel()
            if (closed) cancelWork()
        }
    }

    fun close() {
        closed = true
        if (retainedQueue?.isActive != true) cancelWork()
    }

    private fun cancelWork() {
        uploadJob?.cancel()
        yearJob?.cancel()
    }

    private companion object {
        const val WARM_DATES = 8
        const val DATE_WORKERS = 6
        val publicationYear = Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)""")

        val recentAge = Regex("""^(\d{1,4}) (hour|day|week|month)s? ago$""", RegexOption.IGNORE_CASE)

        fun yearIn(date: String?): Int? {
            date ?: return null
            val recent = recentAge.matchEntire(date.trim())
            if (recent != null) {
                val count = recent.groupValues[1].toInt()
                val (youngest, oldest) = when (recent.groupValues[2].lowercase()) {
                    "hour" -> count / 24 to (count / 24 + 1)
                    "day" -> count to (count + 1)
                    "week" -> count * 7 to (count + 1) * 7
                    else -> count * 28 to (count + 1) * 31
                }
                val now = Clock.System.now()
                val fromYear = (now - (oldest + 1).days).toString().take(4).toIntOrNull()
                val toYear = (now - (youngest - 1).days).toString().take(4).toIntOrNull()
                return fromYear?.takeIf { it == toYear }
            }
            if (date.endsWith(" ago", ignoreCase = true)) return null
            return publicationYear.find(date)?.value?.toIntOrNull()
        }
    }
}
