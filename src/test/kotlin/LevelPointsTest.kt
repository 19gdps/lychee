package dev.xyze.lychee

import dev.xyze.lychee.managers.LevelPointsManager
import dev.xyze.lychee.managers.LevelsManager
import dev.xyze.lychee.managers.UsersManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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
    }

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
        applicationData
    )

    private suspend fun getUserCreatorPoints(userId: Int) = UsersManager.getUserInfo(userId, 19, false, applicationData).creatorPoints

    @Test
    suspend fun `basic rate`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 0,
            application = applicationData
        )

        assertEquals(1, getUserCreatorPoints(user.userId))
    }

    @Test
    suspend fun `super rate`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
            application = applicationData
        )

        assertEquals(4, getUserCreatorPoints(user.userId))
    }

    @Test
    suspend fun `basic rate changed to super`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 0,
            application = applicationData
        )

        assertEquals(1, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
            application = applicationData
        )

        assertEquals(4, getUserCreatorPoints(user.userId))
    }

    @Test
    suspend fun `super rate changed to deletion`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 2,
            application = applicationData
        )

        assertEquals(4, getUserCreatorPoints(user.userId))

        LevelsManager.markLevelDeleted(levelId, applicationData)

        assertEquals(0, getUserCreatorPoints(user.userId))
    }

    @Test
    suspend fun `feature transferred account`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)
        val user2 = UsersManager.createUser("test-device2", "test2", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
            application = applicationData
        )

        assertEquals(2, getUserCreatorPoints(user.userId))

        LevelPointsManager.changeLevelCreator(levelId, user2.userId, applicationData)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
    }

    @Test
    suspend fun `shared creator points`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)
        val user2 = UsersManager.createUser("test-device2", "test2", applicationData)
        val user3 = UsersManager.createUser("test-device3", "test3", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
            application = applicationData
        )

        assertEquals(2, getUserCreatorPoints(user.userId))

        LevelPointsManager.sharePoints(levelId, user2.userId, applicationData)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))

        LevelPointsManager.sharePoints(levelId, user3.userId, applicationData)

        LevelPointsManager.changeLevelCreator(levelId, user2.userId, applicationData)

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
            application = applicationData
        )

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(4, getUserCreatorPoints(user2.userId))
        assertEquals(4, getUserCreatorPoints(user3.userId))
    }

    @Test
    suspend fun `shared creator points with host points disabled`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)
        val user2 = UsersManager.createUser("test-device2", "test2", applicationData)
        val user3 = UsersManager.createUser("test-device3", "test3", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
            application = applicationData
        )

        LevelPointsManager.toggleHostPoints(levelId, true, applicationData)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelPointsManager.sharePoints(levelId, user2.userId, applicationData)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))

        LevelPointsManager.sharePoints(levelId, user3.userId, applicationData)

        LevelPointsManager.changeLevelCreator(levelId, user2.userId, applicationData)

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
            application = applicationData
        )

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
        assertEquals(4, getUserCreatorPoints(user3.userId))

        LevelPointsManager.toggleHostPoints(levelId, false, applicationData)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(4, getUserCreatorPoints(user2.userId))
        assertEquals(4, getUserCreatorPoints(user3.userId))
    }

    @Test
    suspend fun `share removal`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)
        val user2 = UsersManager.createUser("test-device2", "test2", applicationData)
        val user3 = UsersManager.createUser("test-device3", "test3", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
            application = applicationData
        )

        assertEquals(2, getUserCreatorPoints(user.userId))

        LevelPointsManager.sharePoints(levelId, user2.userId, applicationData)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))

        LevelPointsManager.sharePoints(levelId, user3.userId, applicationData)

        LevelPointsManager.changeLevelCreator(levelId, user2.userId, applicationData)

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(2, getUserCreatorPoints(user2.userId))
        assertEquals(2, getUserCreatorPoints(user3.userId))

        LevelPointsManager.removeAllShares(levelId, applicationData)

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
            application = applicationData
        )

        assertEquals(0, getUserCreatorPoints(user.userId))
        assertEquals(4, getUserCreatorPoints(user2.userId))
        assertEquals(0, getUserCreatorPoints(user3.userId))
    }

    @Test
    suspend fun `hot potato`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)
        val user2 = UsersManager.createUser("test-device2", "test2", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
            application = applicationData
        )

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))

        LevelPointsManager.changeLevelCreator(levelId, user2.userId, applicationData)
        LevelPointsManager.changeLevelCreator(levelId, user.userId, applicationData)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
    }

    @Test
    suspend fun `hot potato (but like, evil)`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)
        val user2 = UsersManager.createUser("test-device2", "test2", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
            application = applicationData
        )

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))

        LevelPointsManager.changeLevelCreator(levelId, user.userId, applicationData)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
    }


    @Test
    suspend fun `attempted share with self`() {
        val user = UsersManager.createUser("test-device", "test", applicationData)
        val user2 = UsersManager.createUser("test-device2", "test2", applicationData)

        val levelId = uploadTestLevel(user.userId)

        assertEquals(0, getUserCreatorPoints(user.userId))

        LevelsManager.rateLevel(
            levelId,
            stars = 5,
            difficulty = 1,
            demon = false,
            auto = false,
            rating = 1,
            application = applicationData
        )

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))

        LevelPointsManager.sharePoints(levelId, user.userId, applicationData)

        assertEquals(2, getUserCreatorPoints(user.userId))
        assertEquals(0, getUserCreatorPoints(user2.userId))
    }
}