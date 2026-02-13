package dev.xyze.lychee.services

import dev.xyze.lychee.DatabaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jooq.lychee.tables.Users
import org.jooq.lychee.tables.UserStatGains
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.Comments
import org.jooq.lychee.tables.LevelActions
import org.jooq.kotlin.coroutines.transactionCoroutine
import org.jooq.impl.DSL.*
import kotlin.math.max
import dev.xyze.lychee.gd.models.GJUser
import org.jooq.lychee.enums.BanTypes
import org.jooq.lychee.tables.Actions
import org.jooq.lychee.tables.Bans
import org.jooq.lychee.tables.Chests
import org.jooq.lychee.tables.CommentActions

class UsersService(val database: DatabaseManager) {
    data class UserPair(
        val userId: Int,
        val accountId: Int?,
        val userName: String,
    )

    suspend fun getUser(udid: String, username: String?): UserPair? {
        return withContext(Dispatchers.IO) {
            val user = database.dsl.select(Users.USERS.USER_ID, Users.USERS.NAME, Accounts.ACCOUNTS.ACCOUNT_ID)
                .from(Users.USERS)
                .leftOuterJoin(Accounts.ACCOUNTS)
                .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
                .where(Users.USERS.DEVICE_ID.eq(udid))
                .fetchOne()

            if (user == null && username != null) {
                val userId = database.dsl
                    .insertInto(Users.USERS, Users.USERS.DEVICE_ID, Users.USERS.NAME)
                    .values(udid, username)
                    .returning(Users.USERS.USER_ID)
                    .fetchOne()?.userId ?: return@withContext null

                return@withContext UserPair(userId, null, username)
            }

            // user doesn't exist and no username provided, so we didn't create a user
            if (user == null) {
                return@withContext null
            }

            UserPair(
                userId = user.value1()!!,
                accountId = user.value3(),
                userName = user.value2()!!
            )
        }
    }

    suspend fun getUserFromID(userId: Int): UserPair? = withContext(Dispatchers.IO) {
        val user = database.dsl.select(Users.USERS.USER_ID, Users.USERS.NAME, Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Users.USERS)
            .leftOuterJoin(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(Users.USERS.USER_ID.eq(userId))
            .fetchOne() ?: return@withContext null

        UserPair(
            userId = user.value1()!!,
            accountId = user.value3(),
            userName = user.value2()!!,
        )
    }

    data class UserStats(
        val stars: Int,
        val demons: Int,
        val icon: Int,
        val color1: Int,
        val color2: Int,
        val iconType: Int,
        val coins: Int,
        val special: Int,
    )

    suspend fun updateScore(id: Int, stats: UserStats) {
        withContext(Dispatchers.IO) {
            val currentStats = database.dsl
                .select(
                    Users.USERS.STARS,
                    Users.USERS.DEMONS,
                    Users.USERS.STARS_MAX,
                    Users.USERS.COINS
                )
                .from(Users.USERS)
                .where(Users.USERS.USER_ID.eq(id))
                .fetchOne()

            val originalStars = currentStats?.getValue(Users.USERS.STARS) ?: 0
            val originalDemons = currentStats?.getValue(Users.USERS.DEMONS) ?: 0
            val originalStarsMax = currentStats?.getValue(Users.USERS.STARS_MAX) ?: 0
            val originalCoins = currentStats?.getValue(Users.USERS.COINS) ?: 0

            val starsMod = stats.stars - originalStars
            val demonsMod = stats.demons - originalDemons

            // we're fetching this value anyways, might as well compute it
            val starsMax = max(originalStars, stats.stars)
            val starsMaxMod = starsMax - originalStarsMax
            val coinsMod = stats.coins - originalCoins

            database.dsl.update(Users.USERS)
                .set(Users.USERS.STARS, stats.stars)
                .set(Users.USERS.DEMONS, stats.demons)
                .set(Users.USERS.ICON, stats.icon)
                .set(Users.USERS.COLOR1, stats.color1)
                .set(Users.USERS.COLOR2, stats.color2)
                .set(Users.USERS.ICON_TYPE, stats.iconType)
                .set(Users.USERS.COINS, stats.coins)
                .set(Users.USERS.SPECIAL, stats.special)
                .set(Users.USERS.STARS_MAX, starsMax)
                .set(Users.USERS.STATS_UPDATED, currentOffsetDateTime())
                .where(Users.USERS.USER_ID.eq(id))
                .execute()

            database.dsl.insertInto(
                UserStatGains.USER_STAT_GAINS,
                UserStatGains.USER_STAT_GAINS.USER_ID,
                UserStatGains.USER_STAT_GAINS.STARS,
                UserStatGains.USER_STAT_GAINS.DEMONS,
                UserStatGains.USER_STAT_GAINS.STARS_MAX,
                UserStatGains.USER_STAT_GAINS.COINS,
            ).values(id, starsMod, demonsMod, starsMaxMod, coinsMod).execute()
        }
    }

    suspend fun getTopUsers(creators: Boolean, keepId: String?, count: Int): List<GJUser> {
        val orderField = if (creators) Users.USERS.POINTS else Users.USERS.STARS

        val rankField = rowNumber()
            .over(orderBy(orderField.desc(), Users.USERS.STATS_UPDATED.asc()))
            .`as`("GEN_USER_RANKING")

        // only keep the device id if it is necessary for the user
        val deviceIdField = choose(Users.USERS.DEVICE_ID)
            .`when`(keepId, Users.USERS.DEVICE_ID)

        val banFilter = if (creators)
            Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.creator))
            else Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.leaderboard))

        val users = withContext(Dispatchers.IO) {
            database.dsl.select(
                Users.USERS.USER_ID,
                deviceIdField,
                Users.USERS.NAME,
                Users.USERS.STARS,
                Users.USERS.DEMONS,
                Users.USERS.POINTS,
                Users.USERS.ICON,
                Users.USERS.COLOR1,
                Users.USERS.COLOR2,
                Users.USERS.ICON_TYPE,
                Users.USERS.COINS,
                Users.USERS.SPECIAL,
                Accounts.ACCOUNTS.ACCOUNT_ID,
                rankField
            )
                .from(Users.USERS)
                .leftOuterJoin(Accounts.ACCOUNTS).on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
                .leftOuterJoin(Bans.BANS).on(banFilter)
                .where(orderField.gt(inline(0)).and(Bans.BANS.USER_ID.isNull()))
                .orderBy(orderField.desc(), Users.USERS.STATS_UPDATED.asc())
                .limit(count)
                .fetch()
        }

        return users.map { user ->
            GJUser(
                userName = user.getValue(Users.USERS.NAME)!!,
                userId = user.getValue(Users.USERS.USER_ID)!!,
                stars = user.getValue(Users.USERS.STARS)!!,
                demons = user.getValue(Users.USERS.DEMONS)!!,
                rank = user.getValue(rankField)!!,
                deviceId = user.getValue(deviceIdField),
                creatorPoints = user.getValue(Users.USERS.POINTS)!!,
                icon = user.getValue(Users.USERS.ICON)!!,
                color = user.getValue(Users.USERS.COLOR1)!!,
                color2 = user.getValue(Users.USERS.COLOR2)!!,
                coins = user.getValue(Users.USERS.COINS)!!,
                iconType = user.getValue(Users.USERS.ICON_TYPE)!!,
                special = user.getValue(Users.USERS.SPECIAL)!!,
                accountId = user.getValue(Accounts.ACCOUNTS.ACCOUNT_ID),
            )
        }
    }

    suspend fun getRelativeUser(accountId: Int?, keepId: String?, count: Int): List<GJUser> {
        val countAbove = count/2
        val countBelow = if (count % 2 == 0)
            countAbove - 1
        else
            countAbove

        val rankField = rowNumber()
            .over(orderBy(Users.USERS.STARS.desc(), Users.USERS.STATS_UPDATED.asc()))
            .`as`("GEN_USER_RANKING")
        val rankFieldNamed = field("\"GEN_USER_RANKING\"", Int::class.java)

        // only keep the device id if it is necessary for the user
        val deviceIdField = choose(Users.USERS.DEVICE_ID)
            .`when`(keepId, Users.USERS.DEVICE_ID)
            .`as`("GEN_USER_KEPT_ID")
        val deviceIdFieldNamed = field("\"GEN_USER_KEPT_ID\"", String::class.java)

        // this is more to avoid repeating ourselves, the alias is necessary for the cte (idk why)
        val accountIdField = Accounts.ACCOUNTS.ACCOUNT_ID.`as`("GEN_USER_ACC_ID")
        val accountIdFieldNamed = field("\"GEN_USER_ACC_ID\"", Int::class.java)

        val rankExpr = name("r").`as`(database.dsl.select(
            Users.USERS.USER_ID,
            deviceIdField,
            Users.USERS.NAME,
            Users.USERS.STARS,
            Users.USERS.DEMONS,
            Users.USERS.POINTS,
            Users.USERS.ICON,
            Users.USERS.COLOR1,
            Users.USERS.COLOR2,
            Users.USERS.ICON_TYPE,
            Users.USERS.COINS,
            Users.USERS.SPECIAL,
            accountIdField,
            rankField
        ).from(Users.USERS)
            .leftOuterJoin(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .leftOuterJoin(Bans.BANS)
            .on(Bans.BANS.USER_ID.eq(Users.USERS.USER_ID)
                .and(Bans.BANS.TYPE.eq(BanTypes.leaderboard)))
            .where(Bans.BANS.USER_ID.isNull())
        )

        val currentExpr = name("c").`as`(
            database.dsl
                .select(rankFieldNamed)
                .from(rankExpr)
                .where(deviceIdFieldNamed.eq(keepId))
                .or(accountIdFieldNamed.eq(accountId))
        )

        val users = withContext(Dispatchers.IO) {
            database.dsl
                .with(rankExpr)
                .with(currentExpr)
                .select(asterisk())
                .from(rankExpr)
                .where(rankFieldNamed.between(
                    database.dsl
                        .select(rankFieldNamed.sub(countBelow))
                        .from(currentExpr)
                        .asField(),
                    database.dsl
                        .select(rankFieldNamed.add(countAbove))
                        .from(currentExpr)
                        .asField()
                ))
                .orderBy(rankFieldNamed)
                .fetch()
        }

        return users.map { user ->
            GJUser(
                userName = user.getValue(Users.USERS.NAME)!!,
                userId = user.getValue(Users.USERS.USER_ID)!!,
                stars = user.getValue(Users.USERS.STARS)!!,
                demons = user.getValue(Users.USERS.DEMONS)!!,
                rank = user.getValue(rankField)!!,
                deviceId = user.getValue(deviceIdField),
                creatorPoints = user.getValue(Users.USERS.POINTS)!!,
                icon = user.getValue(Users.USERS.ICON)!!,
                color = user.getValue(Users.USERS.COLOR1)!!,
                color2 = user.getValue(Users.USERS.COLOR2)!!,
                coins = user.getValue(Users.USERS.COINS)!!,
                iconType = user.getValue(Users.USERS.ICON_TYPE)!!,
                special = user.getValue(Users.USERS.SPECIAL)!!,
                accountId = user.getValue(accountIdField),
            )
        }
    }

    suspend fun getTopWeek(keepId: String?, count: Int): List<GJUser> {
        val sumField = sum(UserStatGains.USER_STAT_GAINS.STARS_MAX)
        val demonsSumField = sum(UserStatGains.USER_STAT_GAINS.DEMONS)
            .`as`("DEMONS_GAIN")
        val coinsSumField = sum(UserStatGains.USER_STAT_GAINS.COINS)
            .`as`("COINS_GAIN")

        val rankField = rowNumber()
            // seems like the database isn't aware of the aliased field, but can still order by the aggregate
            .over(orderBy(sumField.desc(), Users.USERS.STATS_UPDATED.asc()))
            .`as`("GEN_USER_RANKING")
        val rankFieldNamed = field("\"GEN_USER_RANKING\"")

        // only keep the device id if it is necessary for the user
        val deviceIdField = choose(Users.USERS.DEVICE_ID)
            .`when`(keepId, Users.USERS.DEVICE_ID)

        val users = withContext(Dispatchers.IO) {
            val innerQuery = database.dsl.select(
                sumField,
                rankField,

                Users.USERS.USER_ID,
                deviceIdField,
                Users.USERS.NAME,
                demonsSumField,
                Users.USERS.POINTS,
                Users.USERS.ICON,
                Users.USERS.COLOR1,
                Users.USERS.COLOR2,
                Users.USERS.ICON_TYPE,
                coinsSumField,
                Users.USERS.SPECIAL,
            )
                .from(UserStatGains.USER_STAT_GAINS)
                .join(Users.USERS)
                .on(Users.USERS.USER_ID.eq(UserStatGains.USER_STAT_GAINS.USER_ID))
                .leftOuterJoin(Bans.BANS)
                .on(Bans.BANS.USER_ID.eq(UserStatGains.USER_STAT_GAINS.USER_ID)
                    .and(Bans.BANS.TYPE.eq(BanTypes.leaderboard)))
                .where(UserStatGains.USER_STAT_GAINS.TIMESTAMP
                    .ge(currentOffsetDateTime().sub(7))
                    .and(Bans.BANS.USER_ID.isNull()))
                .groupBy(Users.USERS.USER_ID)
                .orderBy(rankFieldNamed)
                .limit(count)
                .asTable("WEEK_INNER")

            database.dsl.select(
                asterisk(),
                Accounts.ACCOUNTS.ACCOUNT_ID
            )
                .from(innerQuery)
                .leftOuterJoin(Accounts.ACCOUNTS)
                .on(Accounts.ACCOUNTS.USER_ID.eq(innerQuery.field(Users.USERS.USER_ID)))
        }

        return users.map { user ->
            GJUser(
                userName = user.getValue(Users.USERS.NAME)!!,
                userId = user.getValue(Users.USERS.USER_ID)!!,
                stars = user.getValue(sumField)!!.intValueExact(),
                demons = user.getValue(demonsSumField)!!.intValueExact(),
                rank = user.getValue(rankField)!!,
                deviceId = user.getValue(deviceIdField),
                creatorPoints = user.getValue(Users.USERS.POINTS)!!,
                icon = user.getValue(Users.USERS.ICON)!!,
                color = user.getValue(Users.USERS.COLOR1)!!,
                color2 = user.getValue(Users.USERS.COLOR2)!!,
                coins = user.getValue(coinsSumField)!!.intValueExact(),
                iconType = user.getValue(Users.USERS.ICON_TYPE)!!,
                special = user.getValue(Users.USERS.SPECIAL)!!,
                accountId = user.getValue(Accounts.ACCOUNTS.ACCOUNT_ID),
            )
        }
    }

    suspend fun updateUsername(userId: Int, username: String) {
        withContext(Dispatchers.IO) {
            database.dsl.update(Users.USERS)
                .set(Users.USERS.NAME, username)
                .where(Users.USERS.USER_ID.eq(userId))
                .execute()
        }
    }

    suspend fun mergeUser(oldUserId: Int, newId: Int) {
        withContext(Dispatchers.IO) {
            database.dsl.transactionCoroutine { trx ->
                trx.dsl().update(UserStatGains.USER_STAT_GAINS)
                    .set(UserStatGains.USER_STAT_GAINS.USER_ID, newId)
                    .where(UserStatGains.USER_STAT_GAINS.USER_ID.eq(oldUserId))
                    .execute()

                trx.dsl().update(Levels.LEVELS)
                    .set(Levels.LEVELS.AUTHOR_ID, newId)
                    .where(Levels.LEVELS.AUTHOR_ID.eq(oldUserId))
                    .execute()

                trx.dsl().update(Comments.COMMENTS)
                    .set(Comments.COMMENTS.AUTHOR_ID, newId)
                    .where(Comments.COMMENTS.AUTHOR_ID.eq(oldUserId))
                    .execute()

                trx.dsl().update(LevelActions.LEVEL_ACTIONS)
                    .set(LevelActions.LEVEL_ACTIONS.USER_ID, newId)
                    .where(LevelActions.LEVEL_ACTIONS.USER_ID.eq(oldUserId))
                    .execute()

                trx.dsl().update(CommentActions.COMMENT_ACTIONS)
                    .set(CommentActions.COMMENT_ACTIONS.USER_ID, newId)
                    .where(CommentActions.COMMENT_ACTIONS.USER_ID.eq(oldUserId))
                    .execute()

                trx.dsl().update(Chests.CHESTS)
                    .set(Chests.CHESTS.USER_ID, newId)
                    .where(Chests.CHESTS.USER_ID.eq(oldUserId))
                    .execute()

                trx.dsl().update(Actions.ACTIONS)
                    .set(Actions.ACTIONS.BY_USER, newId)
                    .where(Actions.ACTIONS.BY_USER.eq(oldUserId))
                    .execute()

                // at this point, all ties should be removed
                trx.dsl().delete(Users.USERS)
                    .where(Users.USERS.USER_ID.eq(oldUserId))
                    .execute()
            }
        }
    }

    suspend fun clearUserDevice(userId: Int) = withContext(Dispatchers.IO) {
        database.dsl.update(Users.USERS)
            .setNull(Users.USERS.DEVICE_ID)
            .where(Users.USERS.USER_ID.eq(userId))
            .execute()
    }
}
