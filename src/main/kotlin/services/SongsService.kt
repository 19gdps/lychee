package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jooq.lychee.tables.Songs
import org.jooq.lychee.tables.records.SongsRecord

class SongsService(val database: DatabaseManager) {
    suspend fun getSong(id: Int) {
        withContext(Dispatchers.IO) {
            database.dsl.selectFrom(Songs.SONGS)
                .where(Songs.SONGS.SONG_ID.eq(id))
                .fetchOne()
        }
    }
}
