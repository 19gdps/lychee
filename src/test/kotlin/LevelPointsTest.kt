package dev.xyze.lychee

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import dev.xyze.lychee.managers.LevelPointsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.InetAddress
import java.nio.file.Path


@Testcontainers
class LevelPointsTest {
    @Container
    val dbContainer = PostgreSQLContainer("postgres:18-alpine")

    @field:TempDir
    lateinit var saveDir: Path

    lateinit var applicationData: ApplicationData

    @BeforeEach
    fun testSetup() {
        applicationData = ApplicationData(
                dbContainer.jdbcUrl,
                dbContainer.username,
                dbContainer.password,
                saveDirectory = saveDir,
                levelsDirectory = saveDir,
            )

        (LoggerFactory.getILoggerFactory() as LoggerContext)
            .getLogger("org.jooq")
            .level = Level.DEBUG
    }

    context(_: ApplicationData)
    private suspend fun uploadTestLevel(userId: Int) = LevelsManager.uploadLevel(
        info = LevelsManager.UploadLevelData(
            name = "hi",
            description = "hi",
            version = 1,
            length = 1,
            audioTrack = 1,
            gameVersion = 1,
            auto = false,
            password = 0,
            original = 0,
            twoPlayer = false,
            songId = 0,
            objectCount = 1,
            replayString = "",
            capacityString = null,
            uploadIp = InetAddress.getLoopbackAddress()
        ),
        accountId = null,
        authorId = userId,
        dataFilename = "hi",
        levelHash = "hi",
        reupload = false,
    )

    context(_: ApplicationData)
    private suspend fun getUserCreatorPoints(userId: Int) = UsersManager.getUserInfo(userId, 19, false)!!.creatorPoints

    @Test
    suspend fun `basic rate`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 0,
        )

        assertEquals(1, getUserCreatorPoints(user.userId))
    }

    @Test
    suspend fun `super rate`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
        )

        assertEquals(4, getUserCreatorPoints(user.userId))
    }

    @Test
    suspend fun `basic rate changed to super`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 0,
        )

        assertEquals(1, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
        )

        assertEquals(4, getUserCreatorPoints(user.userId))
    }

    @Test
    suspend fun `super rate changed to deletion`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
        )

        assertEquals(4, getUserCreatorPoints(user.userId))

        LevelsManager.markLevelDeleted(levelId)

        assertEquals(0, getUserCreatorPoints(user.userId))
    }

    @Test
    suspend fun `feature transferred account`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        assertEquals(2, getUserCreatorPoints(user.userId))

        LevelPointsManager.changeLevelCreator(levelId, user2.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
    }

    @Test
    suspend fun `shared creator points`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")
        val user3 = UsersManager.createUser("test-device3", "test3")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        assertEquals(2, getUserCreatorPoints(user.userId))

        LevelPointsManager.sharePoints(levelId, user2.userId)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))

        LevelPointsManager.sharePoints(levelId, user3.userId)

        LevelPointsManager.changeLevelCreator(levelId, user2.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(2, getUserCreatorPoints(user3.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
        )

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(4, getUserCreatorPoints(user2.userId))
        assertEquals(4, getUserCreatorPoints(user3.userId))
    }

    @Test
    suspend fun `shared creator points with host points disabled`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")
        val user3 = UsersManager.createUser("test-device3", "test3")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        LevelPointsManager.toggleHostPoints(levelId, true)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelPointsManager.sharePoints(levelId, user2.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))

        LevelPointsManager.sharePoints(levelId, user3.userId)

        LevelPointsManager.changeLevelCreator(levelId, user2.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
        assertEquals(2, getUserCreatorPoints(user3.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
        )

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
        assertEquals(4, getUserCreatorPoints(user3.userId))

        LevelPointsManager.toggleHostPoints(levelId, false)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(4, getUserCreatorPoints(user2.userId))
        assertEquals(4, getUserCreatorPoints(user3.userId))
    }

    @Test
    suspend fun `share removal`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")
        val user3 = UsersManager.createUser("test-device3", "test3")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        assertEquals(2, getUserCreatorPoints(user.userId))

        LevelPointsManager.sharePoints(levelId, user2.userId)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))

        LevelPointsManager.sharePoints(levelId, user3.userId)

        LevelPointsManager.changeLevelCreator(levelId, user2.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(2, getUserCreatorPoints(user3.userId))

        LevelPointsManager.removeAllShares(levelId)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
        )

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(4, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))
    }

    @Test
    suspend fun `hot potato`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))

        LevelPointsManager.changeLevelCreator(levelId, user2.userId)
        LevelPointsManager.changeLevelCreator(levelId, user.userId)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
    }

    @Test
    suspend fun `hot potato (but like, evil)`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))

        LevelPointsManager.changeLevelCreator(levelId, user.userId)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
    }


    @Test
    suspend fun `attempted share with self`() = context(applicationData) {
        val user = UsersManager.createUser("test-device", "test")
        val user2 = UsersManager.createUser("test-device2", "test2")

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
        )

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))

        LevelPointsManager.sharePoints(levelId, user.userId)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
    }
}