package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.PointShare
import dev.xyze.lychee.api.models.PointShareUser
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.impl.DSL
import org.jooq.lychee.tables.Levels
import org.jooq.lychee.tables.PointShares
import org.jooq.lychee.tables.Users
import java.math.BigDecimal

object LevelPointsManager {

    /**
     * updates the points granted for a level after a rate is performed
     *
     * note: this method assumes that all point shares are up-to-date
     */
    context(applicationData: ApplicationData)
    suspend fun updateLevelPoints(levelId: Int) = applicationData.withTransaction { application ->
        val level = application.dsl.select(
            Levels.LEVELS.STARS, Levels.LEVELS.RATING, Levels.LEVELS.GIVEN_POINTS,
            Levels.LEVELS.DISABLE_POINTS, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.SOFT_DELETED
        )
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        var projectedPoints = 0
        if (level.get(Levels.LEVELS.STARS)!! > 0) {
            projectedPoints++
        }

        val levelRating = level.get(Levels.LEVELS.RATING)!!
        if (levelRating >= 1) {
            projectedPoints += 1 // featured
        }

        if (levelRating >= 2) {
            projectedPoints += 2 // epic
        }

        if (level.get(Levels.LEVELS.SOFT_DELETED) != null) {
            projectedPoints = 0
        }

        val disableHostPoints = level.get(Levels.LEVELS.DISABLE_POINTS)!!
        val initialPoints = level.get(Levels.LEVELS.GIVEN_POINTS)!!
        val pointsMod = projectedPoints - initialPoints

        if (pointsMod == 0) {
            return@withTransaction
        }

        val sharedCreators = application.dsl.select(PointShares.POINT_SHARES.USER_ID)
            .from(PointShares.POINT_SHARES)
            .where(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
            .map { it.value1() }
            .toMutableList()

        if (!disableHostPoints) {
            sharedCreators.add(level.get(Levels.LEVELS.AUTHOR_ID))
        }

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.plus(pointsMod))
            .where(Users.USERS.USER_ID.`in`(sharedCreators))
            .awaitSingle()

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.GIVEN_POINTS, projectedPoints)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()
    }

    context(applicationData: ApplicationData)
    suspend fun toggleHostPoints(levelId: Int, pointsDisabled: Boolean): Unit = applicationData.withTransaction { application ->
        val levelInfo = application.dsl.select(Levels.LEVELS.GIVEN_POINTS, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DISABLE_POINTS)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val alreadyDisabled = levelInfo.value3()
        if (alreadyDisabled == pointsDisabled) {
            return@withTransaction
        }

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.DISABLE_POINTS, pointsDisabled)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val givenPoints = levelInfo.value1() ?: 0
        val author = levelInfo.value2()

        if (givenPoints == 0) {
            return@withTransaction
        }

        val pointsMod = if (pointsDisabled) -givenPoints else givenPoints

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.add(pointsMod))
            .where(Users.USERS.USER_ID.eq(author))
            .awaitSingle()
    }

    context(applicationData: ApplicationData)
    suspend fun sharePoints(levelId: Int, targetUser: Int): Unit = applicationData.withTransaction { application ->
        val levelInfo = application.dsl.select(Levels.LEVELS.GIVEN_POINTS, Levels.LEVELS.AUTHOR_ID)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val givenPoints = levelInfo.value1()
        val author = levelInfo.value2()

        if (targetUser == author) {
            return@withTransaction
        }

        application.dsl.insertInto(PointShares.POINT_SHARES, PointShares.POINT_SHARES.LEVEL_ID, PointShares.POINT_SHARES.USER_ID)
            .values(levelId, targetUser)
            .awaitSingle()

        if (givenPoints == 0) {
            return@withTransaction
        }

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.add(givenPoints))
            .where(Users.USERS.USER_ID.eq(targetUser))
            .awaitSingle()
    }

    context(applicationData: ApplicationData)
    suspend fun removeAllShares(levelId: Int) = applicationData.withTransaction { application ->
        val sharedUsers = application.dsl.select(PointShares.POINT_SHARES.USER_ID)
            .from(PointShares.POINT_SHARES)
            .where(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
            .map { it.value1() }

        if (sharedUsers.isEmpty()) {
            return@withTransaction
        }

        application.dsl.deleteFrom(PointShares.POINT_SHARES)
            .where(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val pointMod = application.dsl.select(Levels.LEVELS.GIVEN_POINTS)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle().value1()

        if (pointMod == 0) {
            return@withTransaction
        }

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.sub(pointMod))
            .where(Users.USERS.USER_ID.`in`(sharedUsers))
            .awaitSingle()
    }

    context(applicationData: ApplicationData)
    suspend fun changeLevelCreator(levelId: Int, targetId: Int) = applicationData.withTransaction { application ->
        val levelInfo = application.dsl.select(Levels.LEVELS.GIVEN_POINTS, Levels.LEVELS.AUTHOR_ID, Levels.LEVELS.DISABLE_POINTS)
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        val originalAuthor = levelInfo.value2()

        if (originalAuthor == targetId) {
            return@withTransaction
        }

        application.dsl.update(Levels.LEVELS)
            .set(Levels.LEVELS.AUTHOR_ID, targetId)
            .where(Levels.LEVELS.LEVEL_ID.eq(levelId))
            .awaitSingle()

        // check if the user has shared points already
        val hasPointShare = application.dsl.select(
            DSL.exists(
                application.dsl.selectOne()
                    .from(PointShares.POINT_SHARES)
                    .where(PointShares.POINT_SHARES.USER_ID.eq(targetId))
                    .and(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
            )
        ).awaitSingle().value1()

        val disableHostPoints = levelInfo.value3() ?: false
        val pointsMod = levelInfo.value1() ?: 0

        if (!disableHostPoints && pointsMod != 0) {
            application.dsl.update(Users.USERS)
                .set(Users.USERS.POINTS, Users.USERS.POINTS.sub(pointsMod))
                .where(Users.USERS.USER_ID.eq(originalAuthor))
                .awaitSingle()
        }

        if (hasPointShare) {
            // if host points are disabled and there's a share, we need to delete the points they have
            application.dsl.deleteFrom(PointShares.POINT_SHARES)
                .where(PointShares.POINT_SHARES.USER_ID.eq(targetId))
                .and(PointShares.POINT_SHARES.LEVEL_ID.eq(levelId))
                .awaitSingle()

            if (pointsMod == 0 || !disableHostPoints) {
                return@withTransaction
            }

            application.dsl.update(Users.USERS)
                .set(Users.USERS.POINTS, Users.USERS.POINTS.sub(pointsMod))
                .where(Users.USERS.USER_ID.eq(targetId))
                .awaitSingle()

            return@withTransaction
        }

        if (disableHostPoints || pointsMod == 0) {
            return@withTransaction
        }

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, Users.USERS.POINTS.add(pointsMod))
            .where(Users.USERS.USER_ID.eq(targetId))
            .awaitSingle()
    }

    context(application: ApplicationData)
    fun getSharedPoints(): List<PointShare> {
        val levelUser = Users.USERS.`as`("level_user")
        val shareUser = Users.USERS.`as`("share_user")

        val shares = application.dsl.select(
            Levels.LEVELS.LEVEL_ID, Levels.LEVELS.AUTHOR_ID, levelUser.NAME,
            PointShares.POINT_SHARES.USER_ID, shareUser.NAME
        )
            .from(Levels.LEVELS)
            .innerJoin(PointShares.POINT_SHARES)
            .on(Levels.LEVELS.LEVEL_ID.eq(PointShares.POINT_SHARES.LEVEL_ID))
            .innerJoin(levelUser)
            .on(levelUser.USER_ID.eq(Levels.LEVELS.AUTHOR_ID))
            .innerJoin(shareUser)
            .on(shareUser.USER_ID.eq(PointShares.POINT_SHARES.USER_ID))
            .orderBy(Levels.LEVELS.LEVEL_ID.desc())

        val grouped = shares.groupBy {
            it.get(Levels.LEVELS.LEVEL_ID)!!
        }

        return grouped.map { (k, v) ->
            val levelInfo = v.first()

            PointShare(
                id = k,
                creatorName = levelInfo.get(levelUser.NAME)!!,
                creatorId = levelInfo.get(Levels.LEVELS.AUTHOR_ID)!!,
                shares = v.map {
                    PointShareUser(
                        name = it.get(shareUser.NAME)!!,
                        id = it.get(PointShares.POINT_SHARES.USER_ID)!!,
                    )
                }
            )
        }
    }

    context(application: ApplicationData)
    fun getUserSharedPoints(userId: Int): List<Int> {
        return application.dsl.select(PointShares.POINT_SHARES.LEVEL_ID)
            .from(PointShares.POINT_SHARES)
            .where(PointShares.POINT_SHARES.USER_ID.eq(userId))
            .mapNotNull { it.value1() }
    }

    context(application: ApplicationData)
    suspend fun recalculateUserPoints(userId: Int) {
        val sharedPoints = application.dsl.select(DSL.coalesce(DSL.sum(Levels.LEVELS.GIVEN_POINTS), BigDecimal.ZERO))
            .from(PointShares.POINT_SHARES)
            .join(Levels.LEVELS)
            .on(Levels.LEVELS.LEVEL_ID.eq(PointShares.POINT_SHARES.LEVEL_ID))
            .where(PointShares.POINT_SHARES.USER_ID.eq(userId))
            .awaitSingle()
            .value1().toInt()

        val ratedPoints = application.dsl.select(DSL.coalesce(DSL.sum(Levels.LEVELS.GIVEN_POINTS), BigDecimal.ZERO))
            .from(Levels.LEVELS)
            .where(Levels.LEVELS.AUTHOR_ID.eq(userId))
            .and(Levels.LEVELS.DISABLE_POINTS.eq(false))
            .awaitSingle()
            .value1().toInt()

        val totalPoints = sharedPoints + ratedPoints

        application.dsl.update(Users.USERS)
            .set(Users.USERS.POINTS, totalPoints)
            .where(Users.USERS.USER_ID.eq(userId))
            .awaitSingle()
    }
}