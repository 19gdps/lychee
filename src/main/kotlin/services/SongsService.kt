package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import dev.xyze.lychee.format.decodeFromGJFormat
import dev.xyze.lychee.gd.models.GJSong
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.request.forms.submitForm
import io.ktor.http.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import org.jooq.lychee.tables.Songs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val REQUEST_BLOCK = 3.seconds
internal const val REQUEST_MAX = 1

internal const val SONGS_URL = "https://www.boomlings.com/database/getGJSongInfo.php"

class SongsService(val database: DatabaseManager) {
    private val client = HttpClient(CIO) {
        install(UserAgent) {
            agent = ""
        }
    }

    private val mutex = Mutex()
    private var nextRefresh = Instant.DISTANT_PAST
    private var requestCount = REQUEST_MAX

    private suspend fun <T> blockRequest(request: suspend () -> T): T {
        mutex.withLock {
            val waitPeriod = nextRefresh - Clock.System.now()
            if (requestCount <= 0) {
                delay(waitPeriod)

                nextRefresh = Clock.System.now() + REQUEST_BLOCK
                requestCount = REQUEST_MAX
            }

            requestCount--
        }

        return request().also {
            // we don't use the request, but we want to run after it
            nextRefresh = Clock.System.now() + REQUEST_BLOCK
        }
    }

    suspend fun getSongFallback(id: Int): GJSong? {
        val possible = fetchSong(id) ?: return null

        if (id in 5_000_000..<10000000) {
            return null
        }

        withContext(Dispatchers.IO) {
            database.dsl.insertInto(Songs.SONGS,
                Songs.SONGS.SONG_ID, Songs.SONGS.TITLE, Songs.SONGS.VIDEO,
                Songs.SONGS.SIZE, Songs.SONGS.DOWNLOAD, Songs.SONGS.ARTIST_ID,
                Songs.SONGS.ARTIST_NAME, Songs.SONGS.ARTIST_YOUTUBE)
                .values(
                    possible.id, possible.title, possible.youtube,
                    possible.size.toBigDecimal(), possible.download, possible.artistId,
                    possible.artistName, possible.artistYoutube
                )
        }

        return possible
    }

    suspend fun getSong(id: Int): GJSong? {
        val song = withContext(Dispatchers.IO) {
            database.dsl.selectFrom(Songs.SONGS)
                .where(Songs.SONGS.SONG_ID.eq(id))
                .fetchOne()
        } ?: return getSongFallback(id)

        return GJSong(
            id = song.songId,
            title = song.title,
            artistId = song.artistId,
            artistName = song.artistName,
            size = song.size.toFloat(),
            youtube = song.video,
            artistYoutube = song.artistYoutube,
            artistApproved = true,
            priority = 0,
            download = song.download,
        )
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun fetchSong(songId: Int) = blockRequest {
        val response = client.submitForm(SONGS_URL, parameters {
            append("secret", "Wmfd2893gb7")
            append("songID", songId.toString())
        })

        if (response.status != HttpStatusCode.OK) {
            null
        } else {
            val body: String = response.body()

            if (body.isEmpty() || body.startsWith('-')) null
            else
                decodeFromGJFormat<GJSong>(body)
        }
    }
}
