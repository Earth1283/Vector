package dev.vector.test

import dev.vector.compat.VelocitySchedulerShim
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS

class VelocitySchedulerTest {
    @Test
    fun `new tasks can unblock tasks already running on the scheduler`() {
        val scheduler = VelocitySchedulerShim()
        val plugin = Any()
        val started = CountDownLatch(4)
        val release = CountDownLatch(1)
        try {
            repeat(4) {
                scheduler.buildTask(plugin, Runnable {
                    started.countDown()
                    release.await()
                }).schedule()
            }
            assertTrue(started.await(5, SECONDS), "The four waiting tasks should start")

            scheduler.buildTask(plugin, Runnable { release.countDown() }).schedule()
            assertTrue(release.await(5, SECONDS), "A new scheduler task should release the waiting tasks")
        } finally {
            release.countDown()
            scheduler.shutdown()
        }
    }
}
