package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiSong
import dev.xyze.lychee.api.models.Paginated
import dev.xyze.lychee.format.decodeFromGJFormat
import dev.xyze.lychee.gd.models.GJSong
import dev.xyze.lychee.utils.WordFilter
import io.ktor.client.call.*
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.prepareGet
import io.ktor.http.*
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.serialization.ExperimentalSerializationApi
import org.jooq.Condition
import org.jooq.JoinType
import org.jooq.Operator
import org.jooq.Record
import org.jooq.SelectQuery
import org.jooq.impl.DSL
import org.jooq.lychee.tables.ReuploadSongs
import org.jooq.lychee.tables.Songs
import java.nio.channels.UnresolvedAddressException

internal const val SONGS_URL = "https://www.boomlings.com/database/getGJSongInfo.php"

object SongsManager {
    context(application: ApplicationData)
    suspend fun getSongFallback(id: Int): ApiSong? {
        if (id in 5_000_000..<10_000_000 || id >= 20_000_000 || id <= 0) {
            return null
        }

        val possible = fetchSong(id) ?: return null

        application.dsl.insertInto(Songs.SONGS,
            Songs.SONGS.SONG_ID, Songs.SONGS.TITLE, Songs.SONGS.VIDEO,
            Songs.SONGS.SIZE, Songs.SONGS.DOWNLOAD, Songs.SONGS.ARTIST_ID,
            Songs.SONGS.ARTIST_NAME, Songs.SONGS.ARTIST_YOUTUBE, Songs.SONGS.INGAME_SONG_SOURCE)
            .values(
                possible.id, possible.title, possible.youtube,
                possible.size.toBigDecimal(), possible.download, possible.artistId,
                possible.artistName, possible.artistYoutube, possible.ingameSongSource,
            )
            .awaitSingle()

        return possible
    }

    context(application: ApplicationData)
    suspend fun getSong(id: Int, withFallback: Boolean = true): ApiSong? {
        val song = application.dsl.selectFrom(Songs.SONGS)
            .where(Songs.SONGS.SONG_ID.eq(id))
            .awaitFirstOrNull()

        if (song == null) {
            return if (withFallback) getSongFallback(id)
                else null
        }

        return ApiSong(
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
            ingameSongSource = song.ingameSongSource ?: 0,
        )
    }

    @OptIn(ExperimentalSerializationApi::class)
    context(application: ApplicationData)
    private suspend fun fetchSong(songId: Int): ApiSong? {
        application.analyticsRegistry?.counter("user.stats", "type", "song_fetch")?.increment()

        val response = application.webClient.submitForm(SONGS_URL, parameters {
            append("secret", "Wmfd2893gb7")
            append("songID", songId.toString())
        }) {
            userAgent("")
        }

        if (response.status != HttpStatusCode.OK) {
            return null
        }

        val body: String = response.body()
        if (body.isEmpty() || body.startsWith('-')) {
            return null
        }

        return decodeFromGJFormat<GJSong>(body).run {
            ApiSong(
                id, title, artistId, artistName,
                size, youtube, artistYoutube, artistApproved,
                priority, download, ingameSongSource
            )
        }
    }

    context(application: ApplicationData)
    private fun buildSongSearchQuery(search: String?, total: Int, page: Int, reuploadOnly: Boolean, count: Boolean): SelectQuery<Record> {
        val query = application.dsl.selectQuery()
        query.addFrom(Songs.SONGS)

        if (count) {
            query.addSelect(DSL.count())
        } else {
            query.addSelect(
                Songs.SONGS.SONG_ID, Songs.SONGS.TITLE, Songs.SONGS.VIDEO,
                Songs.SONGS.SIZE, Songs.SONGS.DOWNLOAD, Songs.SONGS.ARTIST_ID,
                Songs.SONGS.ARTIST_NAME, Songs.SONGS.ARTIST_YOUTUBE, Songs.SONGS.INGAME_SONG_SOURCE
            )
        }

        val possibleId = search?.toIntOrNull()
        if (possibleId != null) {
            query.addConditions(Songs.SONGS.SONG_ID.eq(possibleId))
        }

        var searchCondition: Condition = DSL.trueCondition()

        if (!search.isNullOrEmpty()) {
            searchCondition = searchCondition.and(Songs.SONGS.TITLE.containsIgnoreCase(search))
        }

        if (reuploadOnly) {
            if (possibleId != null) {
                query.addJoin(ReuploadSongs.REUPLOAD_SONGS, JoinType.LEFT_OUTER_JOIN, ReuploadSongs.REUPLOAD_SONGS.REUPLOAD_SONG_ID.eq(Songs.SONGS.SONG_ID))
                searchCondition.and(ReuploadSongs.REUPLOAD_SONGS.REUPLOAD_SONG_ID.isNotNull)
            } else {
                query.addJoin(ReuploadSongs.REUPLOAD_SONGS, ReuploadSongs.REUPLOAD_SONGS.REUPLOAD_SONG_ID.eq(Songs.SONGS.SONG_ID))
            }
        }

        query.addConditions(Operator.OR, searchCondition)

        if (!count) {
            if (possibleId != null) {
                query.addOrderBy(DSL.case_()
                    .`when`(Songs.SONGS.SONG_ID.eq(possibleId), DSL.inline(0))
                    .otherwise(DSL.inline(1))
                )
            }

            query.addOrderBy(Songs.SONGS.SONG_ID.desc())

            query.addLimit(total)
            query.addOffset(page * total)
        }

        return query
    }

    context(_: ApplicationData)
    suspend fun listSongs(query: String?, count: Int, page: Int, reuploadOnly: Boolean): Paginated<ApiSong> {
        val total = buildSongSearchQuery(query, count, page, reuploadOnly, true)
            .awaitSingle().get(0, Int::class.java)

        if (total == 0) {
            return Paginated(emptyList(), 0)
        }

        val data = buildSongSearchQuery(query, count, page, reuploadOnly, false)
            .map { record ->
                ApiSong(
                    id = record.get(Songs.SONGS.SONG_ID)!!,
                    title = record.get(Songs.SONGS.TITLE)!!,
                    artistId = record.get(Songs.SONGS.ARTIST_ID)!!,
                    artistName = record.get(Songs.SONGS.ARTIST_NAME)!!,
                    size = record.get(Songs.SONGS.SIZE)!!.toFloat(),
                    youtube = record.get(Songs.SONGS.VIDEO),
                    artistYoutube = record.get(Songs.SONGS.ARTIST_YOUTUBE),
                    download = record.get(Songs.SONGS.DOWNLOAD)!!,
                    ingameSongSource = record.get(Songs.SONGS.INGAME_SONG_SOURCE)!!,
                )
            }

        return Paginated(data, total)
    }

    context(application: ApplicationData)
    suspend fun editSong(songId: Int, name: String?, author: String?, download: String?): Triple<String, String, String> {
        val originalDetails = application.dsl.select(
            Songs.SONGS.TITLE, Songs.SONGS.ARTIST_NAME, Songs.SONGS.DOWNLOAD
        )
            .from(Songs.SONGS)
            .where(Songs.SONGS.SONG_ID.eq(songId))
            .awaitSingle()

        val originalTitle = originalDetails.value1()!!
        val originalAuthor = originalDetails.value2()!!
        val originalDownload = originalDetails.value3()!!

        application.dsl.update(Songs.SONGS)
            .set(Songs.SONGS.TITLE, name ?: originalTitle)
            .set(Songs.SONGS.ARTIST_NAME, author ?: originalAuthor)
            .set(Songs.SONGS.DOWNLOAD, download ?: originalDownload)
            .where(Songs.SONGS.SONG_ID.eq(songId))
            .awaitSingle()

        return Triple(originalTitle, originalAuthor, originalDownload)
    }

    private fun fixSongUrl(url: String): String {
        if (url.contains("www.dropbox.com")) {
            return url
                .replace("www.dropbox.com", "dl.dropboxusercontent.com")
                .replace("&dl=0", "&dl=1")
                .replace("?dl=0", "?dl=1")
        }

        val gDriveRegex = """/drive\.google\.com/file/d/(\S+)/view""".toRegex()
        val matches = gDriveRegex.find(url)
        if (matches != null) {
            val driveId = matches.groupValues[1]
            return "https://drive.google.com/uc?export=download&id=$driveId"
        }

        return url
    }

    fun fixSongName(baseName: String?): String {
        if (baseName == null) {
            return ""
        }

        val updName = baseName
            .removeSuffix(".mp3")
            .removeSuffix(".webm")
            .removeSuffix(".mp4")
            .removeSuffix(".wav")

        return updName.take(100)
    }

    context(application: ApplicationData)
    suspend fun getSongInfo(url: Url): Pair<String?, Long?>? {
        // dropbox acts unusually when provided a head request
        return try {
            application.webClient.prepareGet(url).execute { response ->
                val contentType = response.contentType()?.toString()
                val contentLength = response.contentLength()

                Pair(contentType, contentLength)
            }
        } catch (_: UnresolvedAddressException) {
            null
        } catch (_: ConnectTimeoutException) {
            return null
        }
    }

    context(application: ApplicationData)
    suspend fun reuploadSong(stringUrl: String, overrideName: String?, overrideArtist: String?): Int {
        val url = parseUrl(fixSongUrl(stringUrl))
            ?: return -2

        if (url.protocol != URLProtocol.HTTP && url.protocol != URLProtocol.HTTPS) {
            return -2
        }

        if (url.host.contains("discordapp.com")) {
            return -2
        }

        val songExists = application.dsl.select(
            DSL.exists(DSL.selectOne().from(Songs.SONGS)
                .where(Songs.SONGS.DOWNLOAD.eq(url.toString()))
            )
        ).awaitSingle().value1()
        if (songExists) {
            return -3
        }

        val name = WordFilter.filter(overrideName ?: fixSongName(url.segments.lastOrNull()))

        val (type, size) = getSongInfo(url)
            ?: return -4

        // bytes -> mb
        val ingameSize = (size?.toDouble() ?: 0.0) / (1024 * 1024)
        if (type == null || !type.startsWith("audio/")) {
            return -4
        }

        val author = WordFilter.filter(overrideArtist ?: "Reupload")

        val songId = application.dsl.insertInto(ReuploadSongs.REUPLOAD_SONGS)
            .defaultValues()
            .returning(ReuploadSongs.REUPLOAD_SONGS.REUPLOAD_SONG_ID)
            .awaitSingle()
            .reuploadSongId

        application.dsl.insertInto(Songs.SONGS,
            Songs.SONGS.SONG_ID, Songs.SONGS.TITLE, Songs.SONGS.ARTIST_NAME,
            Songs.SONGS.SIZE, Songs.SONGS.DOWNLOAD, Songs.SONGS.ARTIST_ID,
            )
            .values(
                songId, name, author,
                ingameSize.toBigDecimal(), url.toString(), 9,
            )
            .awaitSingle()

        return songId ?: -1
    }
}
