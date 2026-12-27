package com.meetily.mobile

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.llm.EngineRun
import com.meetily.mobile.notes.ModelText
import com.meetily.mobile.summarize.AiDisclaimers
import com.meetily.mobile.summarize.DigestOffer
import com.meetily.mobile.summarize.LlmClient
import com.meetily.mobile.summarize.QuotedAiText
import com.meetily.mobile.summarize.WeeklyDigest
import java.text.DateFormat
import java.util.Date

/**
 * "Your week in meetings": always shows the offline digest immediately
 * (meetings, open action items by owner, highlights); with an LLM
 * configured it upgrades in place to a written digest with themes and
 * decisions. The on-device engine writes that by itself; the private
 * endpoint is sent the week only at a tap on "Write with AI", beside a line
 * that names the host (DigestOffer). Shareable as text.
 */
class DigestActivity : AppCompatActivity() {

    private lateinit var digestView: TextView
    private var shareText: String = ""

    /**
     * The written digest as the model produced it (for Report AI output),
     * and the notices of the summaries it was built from.
     */
    @Volatile private var generatedDigest: String? = null
    @Volatile private var generatedModel: String? = null
    @Volatile private var digestNotices: List<String> = emptyList()

    /**
     * The offline digest, for Report AI output while it is the one shown;
     * null when it quotes no summary a model wrote.
     */
    private var offlineReport: AiReport.Subject? = null

    /** The week as the model is given it; null until it is read, when it is empty and with AI off. */
    private var week: List<Pair<String, String>>? = null

    /** The host named beside "Write with AI", while that is offered. */
    private var offeredHost: String? = null

    /** A digest is being written, for this screen or for one before it. */
    private var writing = false

    /** Takes this screen's listener off the run it waits for; see [RetainedRun.Run.whenDone]. */
    private var detachRun: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager.apply(this)
        setContentView(R.layout.activity_digest)
        EdgeToEdge.setUp(this) {
            root(bottom = false)
            list(R.id.edgeScroll)
        }

        val toolbar = findViewById<MaterialToolbar>(R.id.digestToolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.title = getString(R.string.digest_title)
        toolbar.setNavigationOnClickListener { finish() }

        digestView = findViewById(R.id.digestText)
        findViewById<View>(R.id.digestWriteButton).setOnClickListener {
            offeredHost?.let { followEngine(tappedFor = it) }
        }
        val settings = AppSettings(this)
        val useLlm = settings.useLlm && settings.llmConfigured
        val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val formatDate: (Long) -> String = { dateFormat.format(Date(it)) }

        val read = Runnable {
            // Dates first, then this week's meetings one at a time, each
            // reduced to what the digest reads (WeeklyDigest.reduce): a week
            // of long imports held whole did not fit in memory.
            val store = MeetingStore(this)
            val reduced = java.util.IdentityHashMap<com.meetily.mobile.data.Meeting, WeeklyDigest.Reduced>()
            val meetings = WeeklyDigest.loadWeek(
                WeeklyDigest.dated(store::forEachCard), System.currentTimeMillis()
            ) { id ->
                store.loadLight(id)?.let { WeeklyDigest.reduce(it) }?.also { reduced[it.meeting] = it }?.meeting
            }
            if (meetings.isEmpty()) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        digestView.text = getString(R.string.digest_empty)
                    }
                }
                return@Runnable
            }
            // Lines from clinical or legal summaries, and action items a
            // clinical or legal run wrote, bring their notices (the items'
            // run is not the summary shown's after a switch).
            val notices = AiDisclaimers.texts(this, AiDisclaimers.union(meetings))
            digestNotices = notices
            val listing = WeeklyDigest.buildLocal(
                meetings, getString(R.string.digest_unassigned), formatDate,
                more = { resources.getQuantityString(R.plurals.storage_retention_more, it, it) },
                words = meetings.sumOf { reduced[it]?.words ?: 0 }
            )
            val local = AiDisclaimers.appendTo(listing, notices)
            // The listing itself is fixed code, but it quotes each summary's
            // first line and the open action items, so it is reportable when
            // a model wrote any of those, named by the runs that did.
            val quoted = QuotedAiText.quotedRuns(meetings)
            val offline = if (quoted.isEmpty()) {
                null
            } else {
                AiReport.Subject(
                    label = getString(R.string.aisafety_report_action),
                    surface = "weekly_digest_offline",
                    text = listing,
                    templateKey = QuotedAiText.joinKeys(quoted.map { it.template })
                        ?: QuotedAiText.UNRECORDED,
                    modelKey = QuotedAiText.joinKeys(quoted.map { it.model })
                )
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                shareText = local
                ModelText.show(digestView, local)
                DisclaimerViews.copyWithNotices(digestView) { digestNotices }
                offlineReport = offline
                invalidateOptionsMenu()
            }
            if (!useLlm) return@Runnable
            val blocks = WeeklyDigest.contextBlocks(meetings, formatDate) { reduced[it]?.excerpt.orEmpty() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                week = blocks
                followEngine()
            }
        }
        Thread {
            try {
                read.run()
            } catch (_: OutOfMemoryError) {
                // A week too large for the heap costs the digest, not the
                // app and a recording in it. All of it was in read's frame,
                // gone by now.
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (shareText.isEmpty()) {
                        digestView.text = getString(R.string.digest_no_memory)
                    } else {
                        Toast.makeText(this, R.string.digest_llm_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        // The engine or its address may have been changed in Settings since:
        // the line beside the button says where a tap sends now.
        if (offeredHost != null) followEngine()
    }

    override fun onDestroy() {
        // The run outlives this screen and must not keep it.
        detachRun?.invoke()
        detachRun = null
        // Left for good. The digest opened anew does not begin with why an
        // earlier try failed, as if opening it had been another.
        if (isFinishing) week?.let { if (knownRun(it) == null) runs.forget(it) }
        super.onDestroy()
    }

    /**
     * What AI does with the week, by the engine and address in Settings now
     * ([DigestOffer]). [tappedFor] is the host named beside the button when
     * it was tapped; [failed] says a run just ended without a digest.
     */
    private fun followEngine(tappedFor: String? = null, failed: Boolean = false) {
        val blocks = week ?: return
        if (writing || generatedDigest != null) return
        val settings = AppSettings(this)
        val engine = EngineRun.begin(this)
        // Read once: the address named is the address used.
        val baseUrl = settings.llmBaseUrl
        val host = LocalNetworkUi.hostOf(baseUrl)
        val known = knownRun(blocks)
        val step = DigestOffer.step(
            useLlm = settings.useLlm && settings.llmConfigured,
            known = known != null,
            onDevice = engine.onDevice,
            host = host,
            tappedFor = tappedFor,
            failed = failed
        )
        offeredHost = host.takeIf { step == DigestOffer.Step.OFFER }
        findViewById<View>(R.id.digestWriteOffer).visibility =
            if (offeredHost == null) View.GONE else View.VISIBLE
        when (step) {
            DigestOffer.Step.NOTHING -> Unit
            DigestOffer.Step.SHOW -> known?.let { show(it) }
            DigestOffer.Step.WRITE -> write(blocks, settings, baseUrl, engine)
            DigestOffer.Step.OFFER -> {
                val sends = getString(R.string.digest_write_ai_sends, host)
                // A run for this week that is not known ended without a digest.
                val why = runs.existing(blocks)?.let { whyNone(it) }
                A11y.setStatusText(
                    findViewById(R.id.digestWriteSends),
                    if (why == null) sends else "$why\n\n$sends",
                    // Read out as the run ends, not at each return to the screen.
                    announce = failed && why != null
                )
            }
            DigestOffer.Step.UNAVAILABLE ->
                Toast.makeText(this, R.string.digest_llm_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun write(
        blocks: List<Pair<String, String>>,
        settings: AppSettings,
        baseUrl: String,
        engine: EngineRun
    ) {
        if (engine.onDevice && !JobGate.canStartBatch()) {
            // On-device, and a recording, import or summary holds the
            // phone: loading the chat model on top of it is the double
            // load JobGate exists to prevent. The offline digest stands.
            Toast.makeText(this, R.string.digest_llm_busy, Toast.LENGTH_LONG).show()
            return
        }
        // Plain values only: the run outlives this activity, so it must not
        // hold on to it.
        val apiKey = settings.llmApiKey
        val model = settings.llmModel
        val localOnly = settings.localOnlyLlm
        val modelKey = AiReport.modelKey(this, engine)
        show(runs.start(blocks, "digest") {
            Written(LlmClient.digest(baseUrl, apiKey, model, localOnly, engine, blocks), modelKey)
        })
    }

    /** Shows [run] under way, then the digest it wrote, or that there is none. */
    private fun show(run: RetainedRun.Run<Written>) {
        val progress = findViewById<View>(R.id.digestProgress)
        writing = true
        progress.visibility = View.VISIBLE
        detachRun = run.whenDone { done ->
            val upgraded = digestOf(done)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                writing = false
                progress.visibility = View.GONE
                if (upgraded != null) {
                    val withNotices = AiDisclaimers.appendTo(upgraded.text, digestNotices)
                    shareText = withNotices
                    ModelText.show(digestView, withNotices)
                    generatedDigest = upgraded.text
                    generatedModel = upgraded.modelKey
                    invalidateOptionsMenu()
                } else {
                    Toast.makeText(this, R.string.digest_llm_failed, Toast.LENGTH_SHORT)
                        .show()
                    followEngine(failed = true)
                }
            }
        }
    }

    /**
     * Why the endpoint wrote no digest in [run], in the words that may be
     * saved (LocalNetworkUi.savedFailureText); null for any other failure.
     * It can name what to do in Settings, which a toast does not hold and
     * does not wait for. So it stands above the line beside the button until
     * a tap there starts the next run, also for a user who comes back from
     * Settings, or to a screen that was locked or re-created meanwhile.
     */
    private fun whyNone(run: RetainedRun.Run<Written>): String? =
        failureOf(run)?.let { LocalNetworkUi.savedFailureText(this, it) }

    /** A written digest, and what wrote it ([AiReport.modelKey]). */
    private class Written(val text: String, val modelKey: String)

    companion object {
        /**
         * The digest written last, by the week it was written from; see
         * [RetainedRun].
         *
         * Held outside the activity because the activity does not survive a
         * rotation, a theme switch or a fold, and each recreation used to
         * start a whole new digest while the orphaned one kept running to
         * the end — minutes of full CPU on-device, for a result nobody saw.
         * A recreated screen now waits on the same run, and reopening the
         * digest for an unchanged week shows the finished one at once.
         */
        private val runs = RetainedRun<List<Pair<String, String>>, Written>()

        /**
         * The run for exactly [blocks], under way or finished with a digest,
         * or null. One that produced nothing does not count, so it is
         * retried rather than served forever.
         */
        private fun knownRun(blocks: List<Pair<String, String>>): RetainedRun.Run<Written>? =
            runs.existing(blocks)?.takeUnless { it.isDone && digestOf(it) == null }

        /** What a finished [run] wrote, or null when it failed. */
        private fun digestOf(run: RetainedRun.Run<Written>): Written? =
            try { run.get() } catch (_: Exception) { null }

        /** Why a finished [run] failed, or null when it did not. */
        private fun failureOf(run: RetainedRun.Run<Written>): Throwable? =
            try { run.get(); null } catch (e: Exception) { e }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_digest, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        // The written digest is AI output. The offline one is a listing, and
        // reportable only when it quotes a summary a model wrote.
        menu.findItem(R.id.aisafety_action_report_digest)?.isVisible =
            generatedDigest != null || offlineReport != null
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.aisafety_action_report_digest) {
            val text = generatedDigest
            if (text != null) {
                AiReport.show(
                    this,
                    AiReport.Subject(
                        label = getString(R.string.aisafety_report_action),
                        surface = "weekly_digest",
                        text = text,
                        modelKey = generatedModel
                    )
                )
            } else {
                // No written digest yet, so the listing is what is shown.
                offlineReport?.let { AiReport.show(this, it) }
            }
            return true
        }
        if (item.itemId == R.id.action_share_digest) {
            if (shareText.isNotBlank()) {
                com.meetily.mobile.export.MeetingShareFile.clearAll(this)
                try {
                    require(shareText.length <= com.meetily.mobile.export.MeetingShareFile.MAX_TEXT_CHARS)
                    startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.digest_title))
                                putExtra(Intent.EXTRA_TEXT, shareText)
                            },
                            getString(R.string.share_digest)
                        )
                    )
                } catch (_: RuntimeException) {
                    // More than Android hands to another app
                    // (MeetingShareFile.MAX_TEXT_CHARS).
                    Toast.makeText(this, R.string.digest_too_long_to_share, Toast.LENGTH_LONG).show()
                }
            }
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
