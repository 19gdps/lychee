package dev.xyze.lychee.managers

import dev.xyze.lychee.ApplicationData
import dev.xyze.lychee.api.models.ApiTask
import kotlinx.coroutines.reactive.awaitSingle
import org.jooq.lychee.tables.Tasks
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

val TASK_JITTER = 1.hours

object CronManager {
    private data class Task(
        val name: String,
        var nextExecution: Instant? = null,
        var executionInterval: Duration = 24.hours,
        var callback: suspend () -> Unit = {},
    )
    private val tasks = mutableMapOf<String, Task>()

    context(_: ApplicationData)
    fun init() {
        val registeredTasks = getTasks()
        registeredTasks.forEach { task ->
            tasks[task.name] = Task(task.name, task.nextExecution)
        }
    }

    context(_: ApplicationData)
    suspend fun registerTask(
        name: String,
        executionInterval: Duration = 24.hours,
        callback: suspend () -> Unit,
    ) {
        val task = tasks[name]
        if (task == null) {
            val delayOffset = Random.nextLong(-TASK_JITTER.inWholeSeconds, TASK_JITTER.inWholeSeconds)
            val nextExecution = Clock.System.now() + executionInterval + delayOffset.seconds

            val task = Task(name, nextExecution, executionInterval, callback)
            tasks[name] = task

            updateNextTaskTime(name, nextExecution)

            return
        }

        task.executionInterval = executionInterval
        task.callback = callback
    }

    context(_: ApplicationData)
    suspend fun performTask(name: String) {
        val task = tasks[name] ?: return

        val taskFailed = try {
            task.callback()
            false
        } catch (_: Exception) {
            true
        }

        val delayOffset = Random.nextLong(-TASK_JITTER.inWholeSeconds, TASK_JITTER.inWholeSeconds)
        val nextExecution = Clock.System.now() + task.executionInterval + delayOffset.seconds
        task.nextExecution = nextExecution

        // even if it fails, we want to wait a little bit before trying again
        if (taskFailed) {
            updateNextTaskTime(name, nextExecution)
        } else {
            updateTaskTime(name, nextExecution)
        }
    }

    context(_: ApplicationData)
    suspend fun tick() {
        tasks.filter { (_, task) ->
            val nextExecution = task.nextExecution
            if (nextExecution != null) {
                Clock.System.now() > nextExecution
            } else false
        }.forEach { (name, _) ->
            performTask(name)
        }
    }

    context(application: ApplicationData)
    suspend fun updateTaskTime(name: String, nextExecution: Instant) {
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

    context(application: ApplicationData)
    suspend fun updateNextTaskTime(name: String, nextExecution: Instant) {
        val next = nextExecution.toJavaInstant().atOffset(ZoneOffset.UTC)

        application.dsl.insertInto(Tasks.TASKS,
            Tasks.TASKS.NAME,Tasks.TASKS.NEXT_EXECUTION)
            .values(name, next)
            .onConflict()
            .doUpdate()
            .set(Tasks.TASKS.NEXT_EXECUTION, next)
            .awaitSingle()
    }

    context(application: ApplicationData)
    fun getTasks(): List<ApiTask> {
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