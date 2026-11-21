package dev.vector.compat

import com.velocitypowered.api.scheduler.ScheduledTask
import com.velocitypowered.api.scheduler.Scheduler
import com.velocitypowered.api.scheduler.TaskStatus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.function.Consumer

class VelocitySchedulerShim : Scheduler {

    // Plugins can submit tasks and wait for them from another scheduler task.
    // Virtual threads let those tasks run independently, including during startup.
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val tasks = ConcurrentHashMap.newKeySet<TaskImpl>()

    override fun buildTask(plugin: Any, runnable: Runnable): Scheduler.TaskBuilder =
        TaskBuilderImpl(plugin) { runnable.run() }

    override fun buildTask(plugin: Any, consumer: Consumer<ScheduledTask>): Scheduler.TaskBuilder =
        TaskBuilderImpl(plugin) { task -> consumer.accept(task) }

    override fun tasksByPlugin(plugin: Any): Collection<ScheduledTask> = tasks.filter { it.plugin() === plugin }

    fun shutdown() {
        executor.shutdown()
        tasks.forEach { it.cancel() }
        try {
            if (!executor.awaitTermination(3, TimeUnit.SECONDS)) {
                executor.shutdownNow()
            }
        } catch (_: InterruptedException) {
            executor.shutdownNow()
            Thread.currentThread().interrupt()
        }
    }

    private inner class TaskBuilderImpl(
        private val ownerPlugin: Any,
        private val action: (ScheduledTask) -> Unit,
    ) : Scheduler.TaskBuilder {

        private var delayMs: Long = 0L
        private var repeatMs: Long = 0L

        override fun delay(time: Long, unit: TimeUnit): Scheduler.TaskBuilder {
            delayMs = unit.toMillis(time); return this
        }

        override fun repeat(time: Long, unit: TimeUnit): Scheduler.TaskBuilder {
            repeatMs = unit.toMillis(time); return this
        }

        override fun clearDelay(): Scheduler.TaskBuilder { delayMs = 0; return this }
        override fun clearRepeat(): Scheduler.TaskBuilder { repeatMs = 0; return this }

        override fun schedule(): ScheduledTask {
            val task = TaskImpl(ownerPlugin, action, delayMs, repeatMs)
            tasks.add(task)
            try {
                executor.execute(task.future)
            } catch (e: RejectedExecutionException) {
                task.cancel()
                throw e
            }
            return task
        }
    }

    private inner class TaskImpl(
        private val ownerPlugin: Any,
        private val action: (ScheduledTask) -> Unit,
        delayMs: Long,
        repeatMs: Long,
    ) : ScheduledTask {
        private val cancelled = CountDownLatch(1)
        private val firstRun = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delayMs.coerceAtLeast(0))
        private val interval = TimeUnit.MILLISECONDS.toNanos(repeatMs)

        val future = object : FutureTask<Unit>({ runTask() }, Unit) {
            override fun done() {
                tasks.remove(this@TaskImpl)
            }
        }

        private fun runTask() {
            var nextRun = firstRun
            while (!cancelled.await(nextRun - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                action(this)
                if (interval <= 0L) return
                nextRun += interval
            }
        }

        override fun plugin(): Any = ownerPlugin
        override fun status(): TaskStatus = when {
            future.isCancelled -> TaskStatus.CANCELLED
            future.isDone -> TaskStatus.FINISHED
            else -> TaskStatus.SCHEDULED
        }

        override fun cancel() {
            future.cancel(false)
            cancelled.countDown()
        }
    }
}
