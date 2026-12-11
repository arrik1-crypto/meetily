package com.meetily.mobile

import android.app.Application
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.security.AppLock

class RecapApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // First, before anything that could crash: local-only crash capture
        // (writes a file, chains to the system handler — no telemetry).
        com.meetily.mobile.diag.CrashLog.install(this)
        // Native crashes, ANRs and memory kills never reach that handler.
        // Android records them; the new ones become local reports for the
        // same share prompt (a worker thread, nothing sent). NativeWork tags
        // model loads so those records say what was running.
        com.meetily.mobile.diag.NativeWork.init(this)
        com.meetily.mobile.diag.ExitInfoCapture.start(this)

        // Before anything reads the transcription engine: the threads started
        // below, and every activity, service and receiver, all run after this.
        // An upgrade from the old "system" default is pinned to it here rather
        // than silently moved; see AppSettings.migrateEngineDefault.
        AppSettings(this).migrateEngineDefault {
            java.io.File(filesDir, "meetings").list()?.any { it.endsWith(".json") } == true
        }
        // The old example AI endpoint address, saved but never in use, goes.
        AppSettings(this).migrateEndpointExample()
        // The API key and an automatic-send consent are bound to the address
        // they were given for, once, before anything sends.
        AppSettings(this).migrateEndpointBinding()
        // Summary styles remembered per series lose the title words they
        // were stored under (digests from now on).
        AppSettings(this).migrateSeriesTemplates()

        // Night-mode preference is process-wide state; reapply on every start.
        ThemeManager.applyNightMode(AppSettings(this).themeMode)
        // App lock + FLAG_SECURE are enforced from lifecycle callbacks so
        // every activity is covered, including quick-tile entry points.
        AppLock.install(this)
        // System sounds a recording left muted go back once the app is on
        // screen again (a callback only; the work waits for that).
        SystemSoundsGuard.install(this)
        // Re-arm reminder alarms when a force-stop has cleared them (a reboot
        // is BootReceiver's). Not unconditionally: this runs on every cold
        // start, most of them from background broadcasts, and the full re-arm
        // reads every meeting file to find a handful of reminders. Caught
        // here as well as inside: thrown on this thread it would end the
        // process at every start.
        Thread {
            runCatching { com.meetily.mobile.reminders.Reminders.rescheduleAllIfCleared(this) }
        }.start()
        com.meetily.mobile.llm.LocalLlm.init(this)
        // The endpoint checks' context: LlmClient reads Settings through it.
        com.meetily.mobile.security.EndpointTrust.init(this)
        // A library export holds the folder it writes to while it runs; one
        // the process did not live to finish gives it back here. On this
        // thread, not the one below: a run started from Settings meanwhile
        // records its own folder, which a late release would take from it.
        runCatching { LibraryExportRunner.releaseLeftover(this) }
        Thread {
            // Crash reports are kept 30 days at most, with the files beside them.
            runCatching { com.meetily.mobile.diag.CrashLog.expireOld(this) }
            dropRemovedLiteRtModels()
            reselectWithdrawnLlmModel()
            runCatching { com.meetily.mobile.whisper.DiarizationModels.retireLegacySelection(this) }
            // Meetings deleted 30 days ago are erased now rather than at the
            // next daily run; cheap when nothing is due (a listing and a stat).
            runCatching { com.meetily.mobile.data.MeetingTrash(this).purgeDue() }
            // A force-stop cancels the daily clean-up job with every other.
            runCatching { RetentionJobService.ensureScheduled(this) }
            // A video's sound remuxed by a process that died before an import
            // adopted it; this process's own files are told apart and kept.
            runCatching { com.meetily.mobile.whisper.VideoAudioExtractor.sweepStale(this) }
            // A passage removal the process did not live to finish: its new
            // file, or the recording it replaced, is deleted (PassageSwap).
            runCatching { PassageService.recoverLeftovers(this) }
            // A long meeting shared as a file is needed only while the share
            // target reads it; one left from an earlier run goes now.
            runCatching { com.meetily.mobile.export.MeetingShareFile.sweep(this) }
            // What a backup restore had written aside when its process died:
            // up to most of the backup, in a directory no screen lists.
            runCatching { com.meetily.mobile.data.BackupManager.sweepStaleRestore(this) }
            // A photo or file being copied into a meeting when the process
            // died: the part written, aside from the folders backups read.
            runCatching { com.meetily.mobile.data.CopyAside.sweepStale(filesDir) }
            // Last, once swaps and remuxes are settled: removals of audio
            // left half done, then files nothing refers to any more.
            runCatching { OrphanSweep.run(this) }
        }.start()
    }

    /**
     * Reclaims the model directory left behind by the withdrawn LiteRT-LM
     * runtime.
     *
     * An imported `.litertlm` file is measured in gigabytes, and removing the
     * runtime also removed the only screen that could delete it — so without
     * this an upgrade silently strands more disk than the whole app uses. The
     * directory's existence IS the flag: it is only ever created by a build
     * that shipped the runtime, so no preference is needed to make this
     * one-shot, and the stat costs nothing on installs that never had it.
     *
     * The stored `local_llm_runtime` / `litert_*` preferences are left alone
     * deliberately. Nothing reads them any more, so they are inert, and
     * clearing them would mean an edit on every launch to no effect.
     */
    private fun dropRemovedLiteRtModels() {
        runCatching {
            val dir = java.io.File(filesDir, "litert-models")
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    /**
     * Moves the on-device AI selection off a model the catalogue no longer
     * offers (SaulLM 7B, withdrawn when its file was deleted upstream).
     *
     * A stored key that resolves to nothing left Settings marking no model as
     * selected while LocalLlmModels.byKey quietly fell back to the default —
     * which fails outright when the default was never downloaded, even with
     * another model sitting on the phone. So a model already downloaded is
     * preferred, then the default. On every other launch this is one
     * preference read and one stat.
     *
     * The withdrawn model's file goes too, if one ever landed: the picker
     * only lists catalogue models, so a 4 GB orphan would otherwise have no
     * delete button — and would hide "Delete all" when it was the only model
     * on the phone. Exact name only; nothing else in the folder is touched.
     */
    private fun reselectWithdrawnLlmModel() {
        runCatching {
            val orphan = java.io.File(
                com.meetily.mobile.llm.LocalLlmModels.dir(this),
                "Saul-7B-Instruct-v1-Q4_K_M.gguf"
            )
            orphan.delete()
            com.meetily.mobile.data.ResumableDownload.discardPartial(orphan)
        }
        runCatching {
            val settings = AppSettings(this)
            val models = com.meetily.mobile.llm.LocalLlmModels.ALL
            if (models.any { it.key == settings.localLlmModel }) return@runCatching
            val onPhone = models.firstOrNull {
                com.meetily.mobile.llm.LocalLlmModels.isDownloaded(this, it)
            }
            settings.localLlmModel = (onPhone ?: models.first()).key
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // A loaded model is the biggest thing we hold; let it go first.
        if (level >= TRIM_MEMORY_BACKGROUND) {
            com.meetily.mobile.llm.LocalLlm.release()
        }
        // The home search's kept meeting text, up to a quarter of the heap;
        // the home screen's next list reads it again in the background, and
        // searches read what is not kept until then.
        if (com.meetily.mobile.search.SearchTexts.dropsOnTrim(level)) {
            com.meetily.mobile.search.SearchTexts.shared.clear()
        }
    }
}
