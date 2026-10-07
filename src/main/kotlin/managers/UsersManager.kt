package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiBan
import dev.xyze.lychee.api.models.ApiStatGain
import dev.xyze.lychee.api.models.ApiUser
import dev.xyze.lychee.api.models.Paginated
import kotlinx.coroutines.future.await
import kotlinx.coroutines.reactive.awaitFirst
import org.jooq.lychee.tables.Users
import org.jooq.lychee.tables.UserStatGains
import org.jooq.lychee.tables.Accounts
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.Comments
import org.jooq.lychee.tables.LevelActions
import org.jooq.impl.DSL.*
import kotlin.math.max
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.JoinType
import org.jooq.Operator
import org.jooq.Record
import org.jooq.SelectQuery
import org.jooq.impl.DSL
import org.jooq.lychee.enums.BanTypes
import org.jooq.lychee.tables.Actions
import org.jooq.lychee.tables.Bans
import org.jooq.lychee.tables.Chests
import org.jooq.lychee.tables.CommentActions
import org.jooq.lychee.tables.PointShares
import org.jooq.postgres.extensions.types.Inet
import java.net.InetAddress
import java.time.OffsetDateTime
import kotlin.math.roundToInt
import kotlin.time.toKotlinInstant
import kotlin.uuid.toKotlinUuid

const val MAX_STATS_TOLERANCE = 1.1

// hardcoded stats limits that we use when submitting scores to enforce "reasonable" values
// these values are intentionally far beyond reasonable to prevent false positives after several years
const val MAX_STARS_LIMIT = 500_000
const val MAX_DEMONS_LIMIT = 10_000
const val MAX_COINS_LIMIT = 1_000

object UsersManager {
    data class UserPair(
        val userId: Int,
        val accountId: Int?,
        val userName: String,
    )

    context(application: ApplicationData)
    suspend fun createUser(deviceId: String?, username: String): UserPair {
        val userId = application.dsl
            .insertInto(Users.USERS, Users.USERS.DEVICE_ID, Users.USERS.NAME)
            .values(deviceId, username)
            .returning(Users.USERS.USER_ID)
            .awaitSingle().userId!!

        return UserPair(userId, null, username)
    }

    context(application: ApplicationData)
    suspend fun getUser(deviceId: String, username: String?): UserPair? {
        val user = application.dsl.select(Users.USERS.USER_ID, Users.USERS.NAME, Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Users.USERS)
            .leftOuterJoin(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(Users.USERS.DEVICE_ID.eq(deviceId))
            .awaitFirstOrNull()

        if (user == null && !username.isNullOrEmpty()) {
            return this.createUser(deviceId, username)
        }

        // user doesn't exist and no username provided, so we didn't create a user
        if (user == null) {
            return null
        }

        return UserPair(
            userId = user.value1()!!,
            accountId = user.value3(),
            userName = user.value2()!!
        )
    }

    context(application: ApplicationData)
    suspend fun getUserFromID(userId: Int): UserPair? {
        val user = application.dsl.select(Users.USERS.USER_ID, Users.USERS.NAME, Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Users.USERS)
            .leftOuterJoin(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(Users.USERS.USER_ID.eq(userId))
            .awaitFirstOrNull() ?: return null

        return UserPair(
            userId = user.value1()!!,
            accountId = user.value3(),
            userName = user.value2()!!,
        )
    }

    context(application: ApplicationData)
    suspend fun checkStatGainsLimit(userId: Int, ip: InetAddress): Boolean {
        val inet = Inet.inet(ip)

        val targetTime = OffsetDateTime.now().minusMinutes(1)
        val perMinute = application.dsl.selectCount()
            .from(UserStatGains.USER_STAT_GAINS)
            .where(UserStatGains.USER_STAT_GAINS.USER_ID.ne(userId)
                .or(UserStatGains.USER_STAT_GAINS.IP.eq(inet)))
            .and(UserStatGains.USER_STAT_GAINS.TIMESTAMP.ge(targetTime))
            .awaitSingle().value1()

        val perHourTargetTime = OffsetDateTime.now().minusMinutes(60)
        val perHour = application.dsl.selectCount()
            .from(UserStatGains.USER_STAT_GAINS)
            .where(UserStatGains.USER_STAT_GAINS.USER_ID.ne(userId)
                .and(UserStatGains.USER_STAT_GAINS.IP.eq(inet)))
            .and(UserStatGains.USER_STAT_GAINS.TIMESTAMP.ge(perHourTargetTime))
            .awaitSingle().value1()

        return perMinute >= 2 || perHour >= 5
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

        val gameVersion: Int,
        val ip: InetAddress? = null,
        val diamonds: Int = 0,
        val color3: Int = 0,
        val accIcon: Int = 0,
        val accShip: Int = 0,
        val accBall: Int = 0,
        val accUfo: Int = 0,
        val accWave: Int = 0,
        val accRobot: Int = 0,
        val accSpider: Int = 0,
        val accExplosion: Int = 0,
        val accSwing: Int = 0,
        val accJetpack: Int = 0,
    )

    context(application: ApplicationData)
    suspend fun updateScore(id: Int, stats: UserStats) {
        val ip = if (stats.ip != null) Inet.inet(stats.ip) else null

        val currentStats = application.dsl
            .select(
                Users.USERS.STARS,
                Users.USERS.DEMONS,
                Users.USERS.STARS_MAX,
                Users.USERS.COINS
            )
            .from(Users.USERS)
            .where(Users.USERS.USER_ID.eq(id))
            .awaitSingle()

        val originalStars = currentStats?.getValue(Users.USERS.STARS) ?: 0
        val originalDemons = currentStats?.getValue(Users.USERS.DEMONS) ?: 0
        val originalStarsMax = currentStats?.getValue(Users.USERS.STARS_MAX) ?: 0
        val originalCoins = currentStats?.getValue(Users.USERS.COINS) ?: 0

        val starsMod = stats.stars - originalStars
        val demonsMod = stats.demons - originalDemons

        // we're already fetching this value, might as well compute it
        val starsMax = max(originalStars, stats.stars)
        val starsMaxMod = starsMax - originalStarsMax
        val coinsMod = stats.coins - originalCoins

        application.dsl.update(Users.USERS)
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
            .set(Users.USERS.STATS_VERSION, stats.gameVersion)
            .set(Users.USERS.STATS_IP, ip)
            .set(Users.USERS.DIAMONDS, stats.diamonds)
            .set(Users.USERS.COLOR3, stats.color3)
            .set(Users.USERS.CUBE, stats.accIcon)
            .set(Users.USERS.SHIP, stats.accShip)
            .set(Users.USERS.BALL, stats.accBall)
            .set(Users.USERS.UFO, stats.accUfo)
            .set(Users.USERS.WAVE, stats.accWave)
            .set(Users.USERS.ROBOT, stats.accRobot)
            .set(Users.USERS.SPIDER, stats.accSpider)
            .set(Users.USERS.EXPLOSION, stats.accExplosion)
            .set(Users.USERS.SWING, stats.accSwing)
            .set(Users.USERS.JETPACK, stats.accJetpack)
            .where(Users.USERS.USER_ID.eq(id))
            .awaitSingle()

        application.dsl.insertInto(
            UserStatGains.USER_STAT_GAINS,
            UserStatGains.USER_STAT_GAINS.USER_ID,
            UserStatGains.USER_STAT_GAINS.STARS,
            UserStatGains.USER_STAT_GAINS.DEMONS,
            UserStatGains.USER_STAT_GAINS.STARS_MAX,
            UserStatGains.USER_STAT_GAINS.COINS,
            UserStatGains.USER_STAT_GAINS.IP,
            UserStatGains.USER_STAT_GAINS.GAME_VERSION
        )
            .values(
                id,
                starsMod,
                demonsMod,
                starsMaxMod,
                coinsMod,
                ip,
                stats.gameVersion
            )
            .awaitSingle()

        if (stats.stars > MAX_STARS_LIMIT || stats.demons > MAX_DEMONS_LIMIT || stats.coins > MAX_COINS_LIMIT) {
            if (!hasBan(id, BanTypes.LEADERBOARD)) {
                createBan(id, BanTypes.LEADERBOARD, "autoban: detected abuse during score upload (impossibly large stats)")
            }
        }

        if (stats.stars < 0 || stats.demons < 0 || stats.coins < 0) {
            if (!hasBan(id, BanTypes.LEADERBOARD)) {
                createBan(id, BanTypes.LEADERBOARD, "autoban: detected abuse during score upload (negative stats)")
            }
        }

        application.analyticsRegistry?.counter("user.stats", "type", "user_score")?.increment()
    }

    enum class TopStatType {
        STARS, DEMONS, SECRET_COINS, CREATOR_POINTS;
    }

    context(application: ApplicationData)
    suspend fun getTopUsers(sort: TopStatType, keepId: String?, maxVersion: Int?, count: Int): List<ApiUser> {
        val orderField = when (sort) {
            TopStatType.STARS -> Users.USERS.STARS
            TopStatType.DEMONS -> Users.USERS.DEMONS
            TopStatType.SECRET_COINS -> Users.USERS.COINS
            TopStatType.CREATOR_POINTS -> Users.USERS.POINTS
        }

        val rankField = rowNumber()
            .over(orderBy(orderField.desc(), Users.USERS.STATS_UPDATED.asc()))
            .`as`("GEN_USER_RANKING")

        // only keep the device id if it is necessary for the user
        val deviceIdField = choose(Users.USERS.DEVICE_ID)
            .`when`(keepId, Users.USERS.DEVICE_ID)

        val banFilter = if (sort == TopStatType.CREATOR_POINTS)
            Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.CREATOR))
        else Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.LEADERBOARD))

        val users = application.dsl.select(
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
            Accounts.ACCOUNTS.PERMISSION_LEVEL,
            rankField
        )
            .from(Users.USERS)
            .leftOuterJoin(Accounts.ACCOUNTS).on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .leftOuterJoin(Bans.BANS).on(banFilter)
            .where(orderField.gt(inline(0)).and(Bans.BANS.USER_ID.isNull()))
            .and(if (maxVersion != null) Users.USERS.STATS_VERSION.le(maxVersion) else trueCondition())
            .orderBy(orderField.desc(), Users.USERS.STATS_UPDATED.asc())
            .limit(count)
            .fetchAsync()
            .await()

        return users.map { user ->
            ApiUser(
                name = user.getValue(Users.USERS.NAME)!!,
                id = user.getValue(Users.USERS.USER_ID)!!,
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
                permissionLevel = user.getValue(Accounts.ACCOUNTS.PERMISSION_LEVEL),
            )
        }
    }

    context(application: ApplicationData)
    suspend fun getRelativeUser(sort: TopStatType, userId: Int, keepId: String?, maxVersion: Int?, count: Int): List<ApiUser> {
        val orderField = when (sort) {
            TopStatType.STARS -> Users.USERS.STARS
            TopStatType.DEMONS -> Users.USERS.DEMONS
            TopStatType.SECRET_COINS -> Users.USERS.COINS
            TopStatType.CREATOR_POINTS -> Users.USERS.POINTS
        }

        val countAbove = count/2
        val countBelow = if (count % 2 == 0)
            countAbove - 1
        else
            countAbove

        val rankField = rowNumber()
            .over(orderBy(orderField.desc(), Users.USERS.STATS_UPDATED.asc()))
            .`as`("GEN_USER_RANKING")

        // only keep the device id if it is necessary for the user
        val deviceIdField = choose(Users.USERS.DEVICE_ID)
            .`when`(keepId, Users.USERS.DEVICE_ID)
            .`as`("GEN_USER_KEPT_ID")

        val banFilter = if (sort == TopStatType.CREATOR_POINTS)
            Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.CREATOR))
        else Bans.BANS.USER_ID.eq(Users.USERS.USER_ID).and(Bans.BANS.TYPE.eq(BanTypes.LEADERBOARD))

        // create a very small subquery with just the user and its rank, this uses less of the database cache
        val rankedQuery = name("RANKED").`as`(application.dsl.select(
            Users.USERS.USER_ID,
            rankField
        ).from(Users.USERS)
            .leftOuterJoin(Bans.BANS)
            .on(banFilter)
            // force self user to show, even if banned
            .where(Bans.BANS.USER_ID.isNull()
                .or(Users.USERS.USER_ID.eq(userId))
            )
            .and(if (maxVersion != null) Users.USERS.STATS_VERSION.le(maxVersion) else trueCondition())
        )

        val rankedQueryRankedField = rankedQuery.field(rankField)!!

        val currentQuery = name("CURRENT").`as`(
            application.dsl
                .select(rankedQueryRankedField)
                .from(rankedQuery)
                .where(rankedQuery.field(Users.USERS.USER_ID)!!.eq(userId))
        )

        val currentQueryRankedField = currentQuery.field(rankedQueryRankedField)!!

        // join back with users for the rest of the data
        val users = application.dsl
                .with(rankedQuery)
                .with(currentQuery)
            .select(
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
                Accounts.ACCOUNTS.PERMISSION_LEVEL,
                rankedQueryRankedField,
            )
            .from(rankedQuery)
                .join(Users.USERS)
                .on(Users.USERS.USER_ID.eq(rankedQuery.field(Users.USERS.USER_ID)))
                .leftOuterJoin(Accounts.ACCOUNTS)
                .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(rankedQueryRankedField.between(
                application.dsl
                    .select(currentQueryRankedField.sub(countBelow))
                    .from(currentQuery)
                    .asField(),
                application.dsl
                    .select(currentQueryRankedField.add(countAbove))
                    .from(currentQuery)
                    .asField()
            ))
            .orderBy(rankedQueryRankedField)
            .fetchAsync()
            .await()

        return users.map { user ->
            ApiUser(
                name = user.getValue(Users.USERS.NAME)!!,
                id = user.getValue(Users.USERS.USER_ID)!!,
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
                permissionLevel = user.getValue(Accounts.ACCOUNTS.PERMISSION_LEVEL),
            )
        }
    }

    context(application: ApplicationData)
    suspend fun getTopWeek(sort: TopStatType, keepId: String?, count: Int, byDay: Boolean = false, maxVersion: Int? = null): List<ApiUser> {
        val sumField = sum(UserStatGains.USER_STAT_GAINS.STARS_MAX)
            .`as`("STARS_GAIN")
        val demonsSumField = sum(UserStatGains.USER_STAT_GAINS.DEMONS)
            .`as`("DEMONS_GAIN")
        val coinsSumField = sum(UserStatGains.USER_STAT_GAINS.COINS)
            .`as`("COINS_GAIN")

        // the named fields aren't accessible by this point
        val orderField = when (sort) {
            TopStatType.STARS -> sum(UserStatGains.USER_STAT_GAINS.STARS_MAX)
            TopStatType.DEMONS -> sum(UserStatGains.USER_STAT_GAINS.DEMONS)
            TopStatType.SECRET_COINS -> sum(UserStatGains.USER_STAT_GAINS.COINS)
            else -> sum(UserStatGains.USER_STAT_GAINS.STARS_MAX)
        }

        val rankField = rowNumber()
            // seems like the database isn't aware of the aliased field, but can still order by the aggregate
            .over(orderBy(orderField.desc(), max(UserStatGains.USER_STAT_GAINS.TIMESTAMP).asc()))
            .`as`("GEN_USER_RANKING")

        // only keep the device id if it is necessary for the user
        val deviceIdField = choose(Users.USERS.DEVICE_ID)
            .`when`(keepId, Users.USERS.DEVICE_ID)

        val rankedTable = application.dsl.select(
            UserStatGains.USER_STAT_GAINS.USER_ID,
            rankField, sumField, demonsSumField, coinsSumField
        ).from(UserStatGains.USER_STAT_GAINS)
            .leftOuterJoin(Bans.BANS)
            .on(Bans.BANS.USER_ID.eq(UserStatGains.USER_STAT_GAINS.USER_ID)
                .and(Bans.BANS.TYPE.eq(BanTypes.LEADERBOARD)))
            .where(UserStatGains.USER_STAT_GAINS.TIMESTAMP
                .ge(currentOffsetDateTime().sub(if (byDay) 1 else 7))
                .and(Bans.BANS.USER_ID.isNull()))
                .and(if (maxVersion != null) UserStatGains.USER_STAT_GAINS.GAME_VERSION.le(maxVersion) else trueCondition())
            .groupBy(UserStatGains.USER_STAT_GAINS.USER_ID)
            .orderBy(rankField)
            .limit(count)
            .asTable("WEEK_INNER")

        val users = application.dsl.select(
            rankedTable.field(rankField),
            rankedTable.field(sumField),
            rankedTable.field(demonsSumField),
            rankedTable.field(coinsSumField),

            deviceIdField,
            Users.USERS.USER_ID,
            Users.USERS.NAME,
            Users.USERS.POINTS,
            Users.USERS.ICON,
            Users.USERS.COLOR1,
            Users.USERS.COLOR2,
            Users.USERS.ICON_TYPE,
            Users.USERS.SPECIAL,
            Accounts.ACCOUNTS.ACCOUNT_ID,
            Accounts.ACCOUNTS.PERMISSION_LEVEL,
        ).from(rankedTable)
            .join(Users.USERS)
            .on(Users.USERS.USER_ID.eq(rankedTable.field(UserStatGains.USER_STAT_GAINS.USER_ID)))
            .leftOuterJoin(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .fetchAsync()
            .await()

        return users.map { user ->
            ApiUser(
                name = user.getValue(Users.USERS.NAME)!!,
                id = user.getValue(Users.USERS.USER_ID)!!,
                stars = user.getValue(rankedTable.field(sumField))!!.toInt(),
                demons = user.getValue(rankedTable.field(demonsSumField))!!.toInt(),
                rank = user.getValue(rankedTable.field(rankField))!!,
                deviceId = user.getValue(deviceIdField),
                creatorPoints = user.getValue(Users.USERS.POINTS)!!,
                icon = user.getValue(Users.USERS.ICON)!!,
                color = user.getValue(Users.USERS.COLOR1)!!,
                color2 = user.getValue(Users.USERS.COLOR2)!!,
                coins = user.getValue(rankedTable.field(coinsSumField))!!.toInt(),
                iconType = user.getValue(Users.USERS.ICON_TYPE)!!,
                special = user.getValue(Users.USERS.SPECIAL)!!,
                accountId = user.getValue(Accounts.ACCOUNTS.ACCOUNT_ID),
                permissionLevel = user.getValue(Accounts.ACCOUNTS.PERMISSION_LEVEL),
            )
        }
    }

    context(application: ApplicationData)
    suspend fun updateUsername(userId: Int, username: String) {
        application.dsl.update(Users.USERS)
            .set(Users.USERS.NAME, username)
            .where(Users.USERS.USER_ID.eq(userId))
            .awaitSingle()
    }

    context(applicationData: ApplicationData)
    suspend fun deleteUser(userId: Int) {
        applicationData.withTransactionContext {
            val application = contextOf<ApplicationData>()

            application.dsl.deleteFrom(Bans.BANS)
                .where(Bans.BANS.USER_ID.eq(userId))
                .awaitSingle()

            application.dsl.deleteFrom(UserStatGains.USER_STAT_GAINS)
                .where(UserStatGains.USER_STAT_GAINS.USER_ID.eq(userId))
                .awaitSingle()

            application.dsl.update(Actions.ACTIONS)
                .setNull(Actions.ACTIONS.BY_USER)
                .setNull(Actions.ACTIONS.IP)
                .where(Actions.ACTIONS.BY_USER.eq(userId))
                .awaitSingle()

            application.dsl.deleteFrom(Chests.CHESTS)
                .where(Chests.CHESTS.USER_ID.eq(userId))
                .execute()

            val system = getSystemUser()
            mergeUser(userId, system.userId)
        }
    }

    context(applicationData: ApplicationData)
    suspend fun mergeUser(oldUserId: Int, newId: Int) {
        applicationData.withTransactionContext {
            val application = contextOf<ApplicationData>()

            val oldUserBans = application.dsl.select(Bans.BANS.TYPE)
                .from(Bans.BANS)
                .where(Bans.BANS.USER_ID.eq(oldUserId))
                .mapNotNull { it.value1() }

            if (oldUserBans.isNotEmpty()) {
                val newUserBans = application.dsl.select(Bans.BANS.TYPE)
                    .from(Bans.BANS)
                    .where(Bans.BANS.USER_ID.eq(newId))
                    .mapNotNull { it.value1() }

                val neededBans = oldUserBans.filterNot { newUserBans.contains(it) }

                if (neededBans.isNotEmpty()) {
                    application.dsl.update(Bans.BANS)
                        .set(Bans.BANS.USER_ID, newId)
                        .where(Bans.BANS.USER_ID.eq(oldUserId))
                        .and(Bans.BANS.TYPE.`in`(neededBans))
                        .execute()
                }
            }

            val oldPointShares = application.dsl.select(PointShares.POINT_SHARES.LEVEL_ID)
                .from(PointShares.POINT_SHARES)
                .where(PointShares.POINT_SHARES.USER_ID.eq(oldUserId))
                .mapNotNull { it.value1() }

            if (oldPointShares.isNotEmpty()) {
                val newPointShares = application.dsl.select(PointShares.POINT_SHARES.LEVEL_ID)
                    .from(PointShares.POINT_SHARES)
                    .where(PointShares.POINT_SHARES.USER_ID.eq(newId))
                    .mapNotNull { it.value1() }

                val neededShares = oldPointShares.filterNot { newPointShares.contains(it) }

                if (neededShares.isNotEmpty()) {
                    application.dsl.update(PointShares.POINT_SHARES)
                        .set(PointShares.POINT_SHARES.USER_ID, newId)
                        .where(PointShares.POINT_SHARES.USER_ID.eq(oldUserId))
                        .and(PointShares.POINT_SHARES.LEVEL_ID.`in`(neededShares))
                        .execute()
                }
            }

            application.dsl.update(Levels.LEVELS)
                .set(Levels.LEVELS.AUTHOR_ID, newId)
                .where(Levels.LEVELS.AUTHOR_ID.eq(oldUserId))
                .execute()

            // we may move a share to the creator of the level, or move a level to someone with shared points
            // either way, we should clean that up
            val overwrittenShares = application.dsl.select(PointShares.POINT_SHARES.SHARE_ID)
                .from(PointShares.POINT_SHARES)
                .join(Levels.LEVELS)
                .on(Levels.LEVELS.LEVEL_ID.eq(PointShares.POINT_SHARES.LEVEL_ID))
                .where(PointShares.POINT_SHARES.USER_ID.eq(newId))
                .and(Levels.LEVELS.AUTHOR_ID.eq(newId))
                .mapNotNull { it.value1() }

            if (overwrittenShares.isNotEmpty()) {
                application.dsl.deleteFrom(PointShares.POINT_SHARES)
                    .where(PointShares.POINT_SHARES.SHARE_ID.`in`(overwrittenShares))
                    .awaitSingle()
            }

            application.dsl.update(Chests.CHESTS)
                .set(Chests.CHESTS.USER_ID, newId)
                .where(Chests.CHESTS.USER_ID.eq(oldUserId))
                .execute()

            application.dsl.update(UserStatGains.USER_STAT_GAINS)
                .set(UserStatGains.USER_STAT_GAINS.USER_ID, newId)
                .where(UserStatGains.USER_STAT_GAINS.USER_ID.eq(oldUserId))
                .execute()

            application.dsl.update(Comments.COMMENTS)
                .set(Comments.COMMENTS.AUTHOR_ID, newId)
                .where(Comments.COMMENTS.AUTHOR_ID.eq(oldUserId))
                .execute()

            application.dsl.update(LevelActions.LEVEL_ACTIONS)
                .set(LevelActions.LEVEL_ACTIONS.USER_ID, newId)
                .where(LevelActions.LEVEL_ACTIONS.USER_ID.eq(oldUserId))
                .execute()

            application.dsl.update(CommentActions.COMMENT_ACTIONS)
                .set(CommentActions.COMMENT_ACTIONS.USER_ID, newId)
                .where(CommentActions.COMMENT_ACTIONS.USER_ID.eq(oldUserId))
                .execute()

            application.dsl.update(Actions.ACTIONS)
                .set(Actions.ACTIONS.BY_USER, newId)
                .where(Actions.ACTIONS.BY_USER.eq(oldUserId))
                .execute()

            // at this point, all ties should be removed
            application.dsl.delete(Users.USERS)
                .where(Users.USERS.USER_ID.eq(oldUserId))
                .execute()

            LevelPointsManager.recalculateUserPoints(newId)
        }
    }

    context(application: ApplicationData)
    suspend fun clearUserDevice(userId: Int) {
        application.dsl.update(Users.USERS)
            .setNull(Users.USERS.DEVICE_ID)
            .where(Users.USERS.USER_ID.eq(userId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun checkLeaderboardBanned(userId: Int): Boolean {
        return application.dsl.select(
            exists(
                selectOne().from(Bans.BANS)
                    .where(Bans.BANS.USER_ID.eq(userId))
                    .and(Bans.BANS.TYPE.eq(BanTypes.LEADERBOARD))
            )
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun getUserInfo(userId: Int, gameVersion: Int = 19, withRank: Boolean = true): ApiUser? {
        val user = application.dsl.select(
            Users.USERS.USER_ID,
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
            Users.USERS.STATS_UPDATED,
            Accounts.ACCOUNTS.YOUTUBE,
            Users.USERS.CUBE,
            Users.USERS.SHIP,
            Users.USERS.BALL,
            Users.USERS.UFO,
            Users.USERS.WAVE,
            Users.USERS.ROBOT,
            Users.USERS.SPIDER,
            Accounts.ACCOUNTS.TWITTER,
            Accounts.ACCOUNTS.TWITCH,
            Users.USERS.DIAMONDS,
            Users.USERS.EXPLOSION,
            Accounts.ACCOUNTS.PERMISSION_LEVEL,
            Users.USERS.COLOR3,
            Users.USERS.SWING,
            Users.USERS.JETPACK
        ).from(Users.USERS)
            .leftOuterJoin(Accounts.ACCOUNTS).on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(Users.USERS.USER_ID.eq(userId))
            .awaitFirstOrNull() ?: return null

        val userStars = user.getValue(Users.USERS.STARS)!!
        val userStatsUpdated = user.getValue(Users.USERS.STATS_UPDATED)!!

        val rank = if (!withRank || this.checkLeaderboardBanned(userId)) {
            0
        } else {
            application.dsl.selectCount()
                .from(Users.USERS)
                .leftJoin(Bans.BANS)
                .on(Bans.BANS.USER_ID.eq(Users.USERS.USER_ID)
                    .and(Bans.BANS.TYPE.eq(BanTypes.LEADERBOARD)))
                .where(Bans.BANS.USER_ID.isNull)
                .and(Users.USERS.STARS.greaterThan(userStars)
                    .or(Users.USERS.STARS.eq(userStars)
                        .and(Users.USERS.STATS_UPDATED.lessThan(userStatsUpdated))))
                .and(Users.USERS.STATS_VERSION.le(gameVersion))
                .awaitSingle().value1() + 1
        }

        return ApiUser(
            name = user.get(Users.USERS.NAME)!!,
            id = user.get(Users.USERS.USER_ID)!!,
            stars = userStars,
            demons = user.get(Users.USERS.DEMONS)!!,
            globalRank = rank,
            deviceId = null,
            creatorPoints = user.get(Users.USERS.POINTS)!!,
            icon = user.get(Users.USERS.ICON)!!,
            color = user.get(Users.USERS.COLOR1)!!,
            color2 = user.get(Users.USERS.COLOR2)!!,
            coins = user.get(Users.USERS.COINS)!!,
            iconType = user.get(Users.USERS.ICON_TYPE)!!,
            special = user.get(Users.USERS.SPECIAL)!!,
            accountId = user.get(Accounts.ACCOUNTS.ACCOUNT_ID),
            youtube = user.get(Accounts.ACCOUNTS.YOUTUBE),
            cube = user.get(Users.USERS.CUBE),
            ship = user.get(Users.USERS.SHIP),
            ball = user.get(Users.USERS.BALL),
            ufo = user.get(Users.USERS.UFO),
            wave = user.get(Users.USERS.WAVE),
            robot = user.get(Users.USERS.ROBOT),
            spider = user.get(Users.USERS.SPIDER),
            twitter = user.get(Accounts.ACCOUNTS.TWITTER),
            twitch = user.get(Accounts.ACCOUNTS.TWITCH),
            diamonds = user.get(Users.USERS.DIAMONDS),
            explosion = user.get(Users.USERS.EXPLOSION),
            permissionLevel = user.get(Accounts.ACCOUNTS.PERMISSION_LEVEL),
            color3 = user.get(Users.USERS.COLOR3),
            swing = user.get(Users.USERS.SWING),
            jetpack = user.get(Users.USERS.JETPACK),
        )
    }

    context(application: ApplicationData)
    suspend fun lookupTarget(name: String): Int? {
        val idLookup = name.toIntOrNull()
        if (idLookup != null) {
            return idLookup
        }

        return application.dsl.select(Users.USERS.USER_ID)
            .from(Users.USERS)
            .where(Users.USERS.NAME.equalIgnoreCase(name))
            .awaitFirstOrNull()?.value1()
    }

    context(application: ApplicationData)
    suspend fun hasBan(userId: Int, ban: BanTypes): Boolean {
        return application.dsl.select(
            exists(
                application.dsl.selectOne().from(Bans.BANS)
                    .where(
                        Bans.BANS.USER_ID.eq(userId)
                            .and(Bans.BANS.TYPE.eq(ban))
                    )
            )
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    fun buildUserSearchQuery(search: String, page: Int, total: Int, forCount: Boolean): SelectQuery<Record> {
        val query = application.dsl.selectQuery()
        query.addFrom(Users.USERS)

        if (forCount) {
            query.addSelect(count())
        } else {
            query.addSelect(
                Users.USERS.USER_ID, Users.USERS.NAME, Users.USERS.STARS,
                Users.USERS.DEMONS, Users.USERS.POINTS, Users.USERS.ICON,
                Users.USERS.COLOR1, Users.USERS.COLOR2, Users.USERS.ICON_TYPE,
                Users.USERS.COINS, Users.USERS.SPECIAL, Users.USERS.CREATED,
                Accounts.ACCOUNTS.ACCOUNT_ID, Accounts.ACCOUNTS.PERMISSION_LEVEL,
            )

            query.addJoin(Accounts.ACCOUNTS, JoinType.LEFT_OUTER_JOIN, Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
        }

        val possibleId = search.toIntOrNull()
        if (possibleId != null) {
            query.addConditions(Users.USERS.USER_ID.eq(possibleId))
        }

        query.addConditions(Operator.OR, Users.USERS.NAME.containsIgnoreCase(search))

        if (!forCount) {
            if (possibleId != null) {
                query.addOrderBy(case_()
                    .`when`(Users.USERS.USER_ID.eq(possibleId), inline(0))
                    .otherwise(inline(1)))
            }

            query.addOrderBy(length(Users.USERS.NAME).asc(), Users.USERS.STARS.desc())

            query.addLimit(total)
            query.addOffset(page * total)
        }

        return query
    }

    context(application: ApplicationData)
    suspend fun searchUsers(query: String, page: Int, count: Int): Paginated<ApiUser> {
        val total = buildUserSearchQuery(query, page, count, true)
            .awaitSingle().get(0, Int::class.java)

        if (total == 0) {
            return Paginated(emptyList(), 0)
        }

        val data = buildUserSearchQuery(query, page, count, false)
            .map { user ->
                ApiUser(
                    name = user.getValue(Users.USERS.NAME)!!,
                    id = user.getValue(Users.USERS.USER_ID)!!,
                    stars = user.getValue(Users.USERS.STARS)!!,
                    demons = user.getValue(Users.USERS.DEMONS)!!,
                    rank = 0,
                    deviceId = null,
                    creatorPoints = user.getValue(Users.USERS.POINTS)!!,
                    icon = user.getValue(Users.USERS.ICON)!!,
                    color = user.getValue(Users.USERS.COLOR1)!!,
                    color2 = user.getValue(Users.USERS.COLOR2)!!,
                    coins = user.getValue(Users.USERS.COINS)!!,
                    iconType = user.getValue(Users.USERS.ICON_TYPE)!!,
                    special = user.getValue(Users.USERS.SPECIAL)!!,
                    accountId = user.getValue(Accounts.ACCOUNTS.ACCOUNT_ID),
                    created = user.getValue(Users.USERS.CREATED)?.toInstant()?.toKotlinInstant(),
                    permissionLevel = user.getValue(Accounts.ACCOUNTS.PERMISSION_LEVEL),
                )
            }

        return Paginated(data, total)
    }

    context(application: ApplicationData)
    fun getUserGains(userId: Int): List<ApiStatGain> {
        return application.dsl.select(
            UserStatGains.USER_STAT_GAINS.STAT_GAIN_ID,
            UserStatGains.USER_STAT_GAINS.STARS, UserStatGains.USER_STAT_GAINS.DEMONS,
            UserStatGains.USER_STAT_GAINS.COINS, UserStatGains.USER_STAT_GAINS.STARS_MAX,
            UserStatGains.USER_STAT_GAINS.TIMESTAMP
        ).from(UserStatGains.USER_STAT_GAINS)
            .where(UserStatGains.USER_STAT_GAINS.USER_ID.eq(userId))
            .orderBy(UserStatGains.USER_STAT_GAINS.TIMESTAMP.desc())
            .map {
                ApiStatGain(
                    id = it.get(UserStatGains.USER_STAT_GAINS.STAT_GAIN_ID)!!.toKotlinUuid(),
                    stars = it.get(UserStatGains.USER_STAT_GAINS.STARS)!!,
                    demons = it.get(UserStatGains.USER_STAT_GAINS.DEMONS)!!,
                    coins = it.get(UserStatGains.USER_STAT_GAINS.COINS)!!,
                    maxStars = it.get(UserStatGains.USER_STAT_GAINS.STARS_MAX)!!,
                    timestamp = it.get(UserStatGains.USER_STAT_GAINS.TIMESTAMP)!!.toInstant().toKotlinInstant()
                )
            }
    }

    context(application: ApplicationData)
    fun getUserBans(userId: Int): List<ApiBan> {
        return application.dsl.select(
            Bans.BANS.TYPE, Bans.BANS.CREATED, Bans.BANS.REASON
        ).from(Bans.BANS)
            .where(Bans.BANS.USER_ID.eq(userId))
            .orderBy(Bans.BANS.CREATED.desc())
            .map {
                ApiBan(
                    type = it.get(Bans.BANS.TYPE)!!.literal,
                    created = it.get(Bans.BANS.CREATED)!!.toInstant().toKotlinInstant(),
                    reason = it.get(Bans.BANS.REASON)
                )
            }
    }

    context(application: ApplicationData)
    suspend fun createBan(userId: Int, type: BanTypes, reason: String?) {
        application.dsl.insertInto(Bans.BANS, Bans.BANS.TYPE, Bans.BANS.REASON, Bans.BANS.USER_ID)
            .values(type, reason, userId)
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun deleteBan(userId: Int, type: BanTypes) {
        application.dsl.deleteFrom(Bans.BANS)
            .where(Bans.BANS.USER_ID.eq(userId))
            .and(Bans.BANS.TYPE.eq(type))
            .awaitSingle()
    }

    context(application: ApplicationData)
    suspend fun checkIllegalStats(): List<Int> {
        val maxStats = LevelsManager.getMaxStats()

        val maxStars = (maxStats.stars * MAX_STATS_TOLERANCE).roundToInt()
        val maxDemons = (maxStats.demons * MAX_STATS_TOLERANCE).roundToInt()
        val maxCoins = (maxStats.secretCoins * MAX_STATS_TOLERANCE).roundToInt()

        val toBan = application.dsl.select(Users.USERS.USER_ID)
            .from(Users.USERS)
            .leftJoin(Bans.BANS)
            .on(Bans.BANS.TYPE.eq(BanTypes.LEADERBOARD).and(Bans.BANS.USER_ID.eq(Users.USERS.USER_ID)))
            .where(Users.USERS.STARS.greaterThan(maxStars)
                .or(Users.USERS.DEMONS.greaterThan(maxDemons))
                .or(Users.USERS.COINS.greaterThan(maxCoins))
                .or(Users.USERS.STARS.lessThan(Users.USERS.DEMONS.times(10.0/MAX_STATS_TOLERANCE)))
            )
            .and(Bans.BANS.TYPE.isNull)
            .map { it.value1()!! }

        if (toBan.isNotEmpty()) {
            val banReason = "automatic ban: stars>${maxStars} OR demons>${maxDemons} OR coins>${maxCoins}"
            val rows = toBan.map {
                DSL.row(BanTypes.LEADERBOARD, banReason, it)
            }

            application.dsl.insertInto(Bans.BANS, Bans.BANS.TYPE, Bans.BANS.REASON, Bans.BANS.USER_ID)
                .valuesOfRows(rows)
                .awaitSingle()
        }

        return toBan
    }

    context(application: ApplicationData)
    suspend fun checkSystemUser(): Boolean {
        return application.dsl.select(
            exists(selectOne()
                .from(Users.USERS)
                .where(Users.USERS.SYSTEM.isTrue))
        ).awaitSingle().value1()
    }

    context(application: ApplicationData)
    suspend fun getSystemUser(): UserPair {
        if (!checkSystemUser()) {
            application.dsl.insertInto(Users.USERS, Users.USERS.SYSTEM, Users.USERS.NAME)
                .values(true, "Reupload")
                .awaitSingle()
        }

        val userData = application.dsl.select(Users.USERS.USER_ID, Users.USERS.NAME, Accounts.ACCOUNTS.ACCOUNT_ID)
            .from(Users.USERS)
            .leftJoin(Accounts.ACCOUNTS)
            .on(Accounts.ACCOUNTS.USER_ID.eq(Users.USERS.USER_ID))
            .where(Users.USERS.SYSTEM.isTrue)
            .limit(1)
            .awaitFirst()

        return UserPair(
            userId = userData.get(Users.USERS.USER_ID)!!,
            accountId = userData.get(Accounts.ACCOUNTS.ACCOUNT_ID),
            userName = userData.get(Users.USERS.NAME)!!
        )
    }
}