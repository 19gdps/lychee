package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiTask
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.lychee.tables.Tasks
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

object CronManager {
    private data class Task(
        val name: String,
        var nextExecution: Instant? = null,
        var executionInterval: Duration = 24.hours,
        var callback: suspend () -> Unit = {},
    )
    private val tasks = mutableMapOf<String, Task>()

    fun init(application: ApplicationData) {
        val registeredTasks = getTasks(application)
        registeredTasks.forEach { task ->
            tasks[task.name] = Task(task.name, task.nextExecution)
        }
    }

    suspend fun registerTask(
        name: String,
        executionInterval: Duration = 24.hours,
        application: ApplicationData,
        callback: suspend () -> Unit,
    ) {
        val task = tasks[name]
        if (task == null) {
            val nextExecution = Clock.System.now() + executionInterval

            val task = Task(name, nextExecution, executionInterval, callback)
            tasks[name] = task

            updateNextTaskTime(name, nextExecution, application)

            return
        }

        task.executionInterval = executionInterval
        task.callback = callback
    }

    suspend fun performTask(name: String, application: ApplicationData) {
        val task = tasks[name] ?: return

        val taskFailed = try {
            task.callback()
            false
        } catch (_: Exception) {
            true
        }

        val nextExecution = Clock.System.now() + task.executionInterval
        task.nextExecution = nextExecution

        // even if it fails, we want to wait a little bit before trying again
        if (taskFailed) {
            updateNextTaskTime(name, nextExecution, application)
        } else {
            updateTaskTime(name, nextExecution, application)
        }
    }

    suspend fun tick(application: ApplicationData) {
        tasks.filter { (_, task) ->
            val nextExecution = task.nextExecution
            if (nextExecution != null) {
                Clock.System.now() > nextExecution
            } else false
        }.forEach { (name, _) ->
            performTask(name, application)
        }
    }

    suspend fun updateTaskTime(name: String, nextExecution: Instant, application: ApplicationData) {
        val now = OffsetDateTime.now()
        val next = nextExecution.toJavaInstant().atOffset(ZoneOffset.UTC)

        application.dsl.insertInto(Tasks.TASKS,
            Tasks.TASKS.NAME, Tasks.TASKS.LAST_EXECUTED, Tasks.TASKS.NEXT_EXECUTION)
            .values(name, now, next)
            .onConflict()
            .doUpdate()
            .set(Tasks.TASKS.LAST_EXECUTED, now)
            .set(Tasks.TASKS.NEXT_EXECUTION, next)
            .awaitSingle()
    }

    suspend fun updateNextTaskTime(name: String, nextExecution: Instant, application: ApplicationData) {
        val next = nextExecution.toJavaInstant().atOffset(ZoneOffset.UTC)

        application.dsl.insertInto(Tasks.TASKS,
            Tasks.TASKS.NAME,Tasks.TASKS.NEXT_EXECUTION)
            .values(name, next)
            .onConflict()
            .doUpdate()
            .set(Tasks.TASKS.NEXT_EXECUTION, next)
            .awaitSingle()
    }

    fun getTasks(application: ApplicationData): List<ApiTask> {
        return application.dsl.selectFrom(Tasks.TASKS)
            .orderBy(Tasks.TASKS.NAME.desc())
            .map {
                ApiTask(
                    name = it.name,
                    lastExecuted = it.lastExecuted?.toInstant()?.toKotlinInstant(),
                    nextExecution = it.nextExecution?.toInstant()?.toKotlinInstant(),
                )
            }
    }
}