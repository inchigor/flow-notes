package com.flownotes.syncprobe

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class ExpiryProbeTest {
    @Test
    fun schedule() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveExpiryProbe") == "true")
        val manager = WorkManager.getInstance(runner.targetContext)
        val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val baseline = OneTimeWorkRequestBuilder<ExpiryProbeWorker>().setConstraints(network)
            .setInputData(workDataOf("mode" to "baseline")).build()
        val reboot = OneTimeWorkRequestBuilder<ExpiryProbeWorker>().setConstraints(network)
            .setInputData(workDataOf("mode" to "reboot")).setInitialDelay(120, TimeUnit.SECONDS).build()
        val expiry = OneTimeWorkRequestBuilder<ExpiryProbeWorker>().setConstraints(network)
            .setInputData(workDataOf("mode" to "expiry")).setInitialDelay(70, TimeUnit.MINUTES).build()
        manager.beginUniqueWork("token-baseline", ExistingWorkPolicy.REPLACE, baseline)
            .then(listOf(reboot, expiry)).enqueue().result.get(30, TimeUnit.SECONDS)
        println("Baseline: ${baseline.id}; reboot: ${reboot.id}; expiry: ${expiry.id}")
    }
}
