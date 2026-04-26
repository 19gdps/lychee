package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiSong
import dev.xyze.lychee.api.models.ApiSongSearchResponse
import dev.xyze.lychee.format.decodeFromGJFormat
import dev.xyze.lychee.gd.models.GJSong
import io.ktor.client.call.*
import io.ktor.client.request.forms.submitForm
import io.ktor.http.*
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.serialization.ExperimentalSerializationApi
import org.jooq.Record
import org.jooq.SelectQuery
import org.jooq.impl.DSL
import org.jooq.lychee.tables.ReuploadSongs
import org.jooq.lychee.tables.Songs

internal const val SONGS_URL = "https://www.boomlings.com/database/getGJSongInfo.php"

object SongsManager {
    suspend fun getSongFallback(id: Int, application: ApplicationData): GJSong? {
        val possible = fetchSong(id, application) ?: return null

        if (id in 5_000_000..<10000000) {
            return null
        }

        application.dsl.insertInto(Songs.SONGS,
            Songs.SONGS.SONG_ID, Songs.SONGS.TITLE, Songs.SONGS.VIDEO,
            Songs.SONGS.SIZE, Songs.SONGS.DOWNLOAD, Songs.SONGS.ARTIST_ID,
            Songs.SONGS.ARTIST_NAME, Songs.SONGS.ARTIST_YOUTUBE)
            .values(
                possible.id, possible.title, possible.youtube,
                possible.size.toBigDecimal(), possible.download, possible.artistId,
                possible.artistName, possible.artistYoutube
            )
            .awaitSingle()

        return possible
    }

    suspend fun getSong(id: Int, application: ApplicationData): GJSong? {
        val song = application.dsl.selectFrom(Songs.SONGS)
            .where(Songs.SONGS.SONG_ID.eq(id))
            .awaitFirstOrNull() ?: return getSongFallback(id, application)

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
    private suspend fun fetchSong(songId: Int, application: ApplicationData): GJSong? {
        val response = application.webClient.submitForm(SONGS_URL, parameters {
            append("secret", "Wmfd2893gb7")
            append("songID", songId.toString())
        }) {
            userAgent("")
        }

        return if (response.status != HttpStatusCode.OK) {
            null
        } else {
            val body: String = response.body()

            if (body.isEmpty() || body.startsWith('-')) null
            else
                decodeFromGJFormat<GJSong>(body)
        }
    }

    private fun buildSongSearchQuery(search: String?, total: Int, page: Int, reuploadOnly: Boolean, count: Boolean, application: ApplicationData): SelectQuery<Record> {
        val query = application.dsl.selectQuery()
        query.addFrom(Songs.SONGS)

        if (count) {
            query.addSelect(DSL.count())
        } else {
            query.addSelect(
                Songs.SONGS.SONG_ID, Songs.SONGS.TITLE, Songs.SONGS.VIDEO,
                Songs.SONGS.SIZE, Songs.SONGS.DOWNLOAD, Songs.SONGS.ARTIST_ID,
                Songs.SONGS.ARTIST_NAME, Songs.SONGS.ARTIST_YOUTUBE
            )
        }

        if (!search.isNullOrEmpty()) {
            query.addConditions(Songs.SONGS.TITLE.containsIgnoreCase(search))
        }

        if (reuploadOnly) {
            query.addJoin(ReuploadSongs.REUPLOAD_SONGS, ReuploadSongs.REUPLOAD_SONGS.REUPLOAD_SONG_ID.eq(Songs.SONGS.SONG_ID))
        }

        if (!count) {
            query.addOrderBy(Songs.SONGS.SONG_ID.desc())

            query.addLimit(total)
            query.addOffset(page * total)
        }

        return query
    }

    suspend fun listSongs(query: String?, count: Int, page: Int, reuploadOnly: Boolean, application: ApplicationData): ApiSongSearchResponse {
        val total = buildSongSearchQuery(query, count, page, reuploadOnly, true, application)
            .awaitSingle().get(0, Int::class.java)

        if (total == 0) {
            return ApiSongSearchResponse(emptyList(), 0)
        }

        val data = buildSongSearchQuery(query, count, page, reuploadOnly, false, application)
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
                )
            }

        return ApiSongSearchResponse(data, total)
    }

    suspend fun editSong(songId: Int, name: String?, author: String?, download: String?, application: ApplicationData): Triple<String, String, String> {
        val originalDetails = application.dsl.select(
            Songs.SONGS.TITLE, Songs.SONGS.ARTIST_NAME, Songs.SONGS.DOWNLOAD
        )
            .where(Songs.SONGS.SONG_ID.eq(songId))
            .awaitSingle()

        val originalTitle = originalDetails.value1()!!
        val originalAuthor = originalDetails.value2()!!
        val originalDownload = originalDetails.value3()!!

        application.dsl.update(Songs.SONGS)
            .set(Songs.SONGS.TITLE, name ?: originalTitle)
            .set(Songs.SONGS.ARTIST_NAME, author ?: originalAuthor)
            .set(Songs.SONGS.DOWNLOAD, download ?: originalDownload)
            .awaitSingle()

        return Triple(originalTitle, originalAuthor, originalDownload)
    }
}
