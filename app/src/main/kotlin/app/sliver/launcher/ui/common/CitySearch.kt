package app.sliver.launcher.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.sliver.core.config.Place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Completed search: [places] is null when the search failed. A null reply means "not searched". */
data class CityReply(val places: List<Place>?)

/**
 * Shared city-search state for the guide and the weather settings page.
 * Only the search state is shared; each screen keeps its own look and wording.
 *
 * Editing the query cancels any in-flight search and clears its results, disposing
 * cancels it too, and a second submit while one is running is ignored. The job is
 * assigned before it starts so a repository that returns without suspending cannot
 * slip past the in-flight guard.
 */
class CitySearchState(initialQuery: String = "", initialReply: CityReply? = null) {
    var query by mutableStateOf(initialQuery)
    var reply by mutableStateOf(initialReply)
    var job by mutableStateOf<Job?>(null)
        private set

    val searching: Boolean get() = job != null

    fun cancelSearch() {
        job?.cancel()
        job = null
    }

    fun onQueryChange(value: String) {
        cancelSearch()
        query = value
        reply = null
    }

    fun clear() {
        cancelSearch()
        query = ""
        reply = null
    }

    fun search(
        scope: CoroutineScope,
        isCurrent: () -> Boolean = { true },
        search: suspend (String) -> List<Place>?,
    ) {
        val name = query.trim()
        if (!isCurrent() || name.isEmpty() || job != null) return
        reply = null
        val newJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val places = try {
                    search(name)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                ensureActive()
                if (isCurrent()) reply = CityReply(places)
            } finally {
                if (isActive) job = null
            }
        }
        job = newJob
        newJob.start()
    }
}

// Only completed searches are saved; an in-flight request is cancelled with its screen.
private val citySearchSaver = listSaver<CitySearchState, Any>(
    save = { state ->
        buildList {
            add(state.query)
            add(state.reply != null)
            state.reply?.let { reply ->
                add(reply.places != null)
                reply.places.orEmpty().forEach { place ->
                    add(place.name)
                    add(place.latitude)
                    add(place.longitude)
                }
            }
        }
    },
    restore = { saved ->
        val reply = if (saved.size > 2 && saved[1] == true) {
            CityReply(
                if (saved[2] == true) saved.drop(3).chunked(3).map { (name, lat, lon) ->
                    Place(name as String, lat as Double, lon as Double)
                } else null,
            )
        } else null
        CitySearchState(saved[0] as String, reply)
    },
)

@Composable
fun rememberCitySearch(): CitySearchState =
    rememberSaveable(stateSaver = citySearchSaver) { mutableStateOf(CitySearchState()) }.value
