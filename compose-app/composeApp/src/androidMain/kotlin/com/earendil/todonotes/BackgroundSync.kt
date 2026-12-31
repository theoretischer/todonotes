package com.earendil.todonotes

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Gleicht auch bei geschlossener App regelmäßig ab. Sonst klingelt eine Aufgabe,
 * die anderswo angelegt wurde (Web, PC, Assistent), erst nach dem nächsten Öffnen:
 * die Alarme plant der Sync.
 *
 * Android führt das frühestens alle 15 Minuten aus, im Ruhezustand seltener.
 */
class BackgroundSyncService : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.IO).launch {
            // Ohne Anmeldung tut sync() nichts; Fehler behält es für sich.
            ContainerAccess.get(applicationContext).syncManager.sync()
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false // der nächste Durchlauf kommt ohnehin
    }

    companion object {
        private const val JOB_ID = 1
        private const val EVERY_MS = 15 * 60 * 1000L

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            // Neu planen würde die laufende Wartezeit jedes Mal von vorn beginnen.
            if (scheduler.getPendingJob(JOB_ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, BackgroundSyncService::class.java))
                    .setPeriodic(EVERY_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true) // übersteht einen Neustart
                    .build()
            )
        }
    }
}

/** Plant den Abgleich nach einem App-Update, ohne dass die App geöffnet werden muss. */
class AppUpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) BackgroundSyncService.schedule(context)
    }
}
