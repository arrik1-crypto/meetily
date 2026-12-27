package com.meetily.mobile

import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.meetily.mobile.data.CompleteActionItem
import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.export.ExportFile
import com.meetily.mobile.export.TaskExport
import com.meetily.mobile.notes.ModelText
import com.meetily.mobile.reminders.Reminders
import com.meetily.mobile.summarize.AiDisclaimers
import com.meetily.mobile.summarize.QuotedAiText
import java.text.DateFormat
import java.util.Date

/**
 * Every open action item across the whole library, newest meetings first.
 * Checking one off writes `done` back into the owning meeting (and cancels
 * its reminder); long-pressing a row opens that meeting.
 */
class FollowUpsActivity : AppCompatActivity() {

    private lateinit var store: MeetingStore
    private lateinit var list: RecyclerView
    private lateinit var emptyView: TextView

    /**
     * Library reads happen here, never on the main thread: they scan every
     * meeting file, which grows with use. One thread, so a burst of resumes
     * applies in order.
     */
    private val loader = java.util.concurrent.Executors.newSingleThreadExecutor {
        Thread(it, "followups-load")
    }

    /** The meetings behind the rows on screen, reused by the exports. */
    private var shown: List<Meeting> = emptyList()

    /** The rows on screen, and what was checked off since [shown] was loaded. */
    private val rows = FollowUpRows()
    private val adapter = Adapter()

    private val exportIcs = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument(
            "text/calendar"
        )
    ) { uri ->
        if (uri != null) writeIcs(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager.apply(this)
        setContentView(R.layout.activity_followups)
        EdgeToEdge.setUp(this) {
            root(bottom = false)
            list(R.id.followUpList)
        }
        store = MeetingStore(this)
        list = findViewById(R.id.followUpList)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        emptyView = findViewById(R.id.followUpEmpty)
        val toolbar = findViewById<MaterialToolbar>(R.id.followUpsToolbar)
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.inflateMenu(R.menu.menu_followups)
        toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_export_tasks) {
                showExportChoices()
                true
            } else if (item.itemId == R.id.aisafety_action_report_tasks) {
                // The items were extracted by the summary runs that wrote
                // them, as recorded with the items.
                val runs = meetingsWithOpenItems().map {
                    com.meetily.mobile.data.SummaryAlternatives.actionItemsRun(it)
                }
                AiReport.show(
                    this,
                    AiReport.Subject(
                        label = getString(R.string.aisafety_report_action),
                        surface = "follow_ups",
                        text = TaskExport.text(openItems().take(REPORTED_ITEMS)),
                        templateKey = QuotedAiText.joinKeys(runs.map { it.template }),
                        modelKey = QuotedAiText.joinKeys(runs.map { it.model })
                    )
                )
                true
            } else {
                false
            }
        }
    }

    override fun onDestroy() {
        loader.shutdown()
        super.onDestroy()
    }

    // --- Export / handoff to task apps --------------------------------------

    /** Open items as last loaded; checked-off rows drop out on the next load. */
    private fun openItems(): List<TaskExport.Item> = openItemsOf(shown, rows.ticks())

    /** The meetings with an item still open here. */
    private fun meetingsWithOpenItems(): List<Meeting> {
        val ticked = rows.ticks()
        return shown.filter { openItemsOf(listOf(it), ticked).isNotEmpty() }
    }

    /**
     * The fixed notices of the summary runs the open items came from, by
     * the run that wrote the items (not the summary shown now, which a
     * switch may have changed), so a clinical plan's drugs and doses carry
     * the clinical notice wherever they are shared.
     */
    private fun openItemNotices(): List<String> = AiDisclaimers.texts(
        this,
        AiDisclaimers.unionActionItems(meetingsWithOpenItems())
    )

    private fun showExportChoices() {
        if (openItems().isEmpty()) {
            Toast.makeText(this, R.string.no_action_items, Toast.LENGTH_SHORT).show()
            return
        }
        val options = arrayOf(
            getString(R.string.export_actions_text),
            getString(R.string.export_actions_ics)
        )
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.export_actions_title)
            .setItems(options) { _, which ->
                if (which == 0) {
                    try {
                        shareText()
                    } catch (_: Throwable) {
                        // More than Android hands to another app
                        // (MeetingShareFile.MAX_TEXT_CHARS), or than there
                        // is memory for.
                        Toast.makeText(this, R.string.followups_too_many_to_share, Toast.LENGTH_LONG).show()
                    }
                } else {
                    try {
                        exportIcs.launch("recap-followups.ics")
                    } catch (e: Exception) {
                        Toast.makeText(
                            this,
                            getString(
                                R.string.export_failed,
                                e.message ?: getString(R.string.platform_error_no_picker)
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Throws when the text is longer than a share can be. */
    private fun shareText() {
        val text = AiDisclaimers.appendTo(TaskExport.text(openItems()), openItemNotices())
        require(text.length <= com.meetily.mobile.export.MeetingShareFile.MAX_TEXT_CHARS)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.followups_title))
            putExtra(Intent.EXTRA_TEXT, text)
        }
        com.meetily.mobile.export.MeetingShareFile.clearAll(this)
        startActivity(
            Intent.createChooser(send, getString(R.string.export_actions_text))
        )
    }

    /**
     * Built from a fresh read rather than from [shown]: after a rotation or a
     * process death while the file picker was open, the result reaches a new
     * screen before its first load has landed, and an empty calendar was
     * written and reported as exported. On [loader], after any tick still
     * being written, so the read sees it.
     */
    private fun writeIcs(uri: android.net.Uri) {
        val texts = com.meetily.mobile.export.ExportTextResources.load(this)
        val ticked = rows.ticks()
        // The destination is often a cloud provider; its stream can block.
        loader.execute {
            val error = try {
                // Said below when it fails as a whole, not taken for a list
                // with nothing open. A meeting too large to be read leaves
                // only itself out (LightJson.orNull), as on this screen.
                val items = openItemsOf(withOpenItems(store), ticked)
                if (items.isEmpty()) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (openItems().isEmpty()) {
                            Toast.makeText(this, R.string.no_action_items, Toast.LENGTH_SHORT).show()
                        } else {
                            // The items on the screen are of meetings that
                            // could not be read just now.
                            Toast.makeText(this, R.string.followups_failed, Toast.LENGTH_LONG).show()
                        }
                    }
                    return@execute
                }
                val ics = TaskExport.ics(items, System.currentTimeMillis(), texts)
                ExportFile.open(this, uri)?.use { out ->
                    out.write(ics.toByteArray(Charsets.UTF_8))
                } ?: throw RuntimeException(getString(R.string.platform_error_no_destination))
                null
            } catch (e: Exception) {
                e.message ?: getString(R.string.platform_error_unknown)
            } catch (_: OutOfMemoryError) {
                // Uncaught it would end Recap, and a recording with it.
                getString(R.string.platform_error_memory)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (error == null) {
                    Toast.makeText(this, R.string.export_done, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this, getString(R.string.export_failed, error), Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Ticks made before this read are written before it (same thread),
        // so the read has them; only those may be forgotten when it lands.
        val tickedBefore = rows.ticks()
        // Titles, dates, action items and what decides the summary's
        // notice (openItemNotices) — never transcripts.
        loader.execute {
            val loaded: List<Meeting>
            val next: List<FollowUpRows.Row>
            try {
                loaded = withOpenItems(store)
                val dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM)
                val timeFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                next = FollowUpRows.of(
                    loaded, { dateFormat.format(Date(it)) }, { timeFormat.format(Date(it)) }
                )
            } catch (_: Throwable) {
                runOnUiThread {
                    // Rows from an earlier read stay as they are.
                    if (isFinishing || isDestroyed || rows.rows.isNotEmpty()) return@runOnUiThread
                    A11y.setStatusText(emptyView, getString(R.string.followups_failed), announce = true)
                    emptyView.visibility = View.VISIBLE
                }
                return@execute
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                shown = loaded
                // Nothing changed since the last visit: the rows stay as they are.
                if (rows.load(next, tickedBefore)) adapter.notifyDataSetChanged()
                emptyView.setText(R.string.followups_empty)
                emptyView.visibility = if (next.isEmpty()) View.VISIBLE else View.GONE
                list.visibility = if (next.isEmpty()) View.GONE else View.VISIBLE
            }
        }
    }

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(layoutInflater.inflate(R.layout.item_action, parent, false))

        override fun getItemCount(): Int = rows.rows.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(rows.rows[position])
        }
    }

    private inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val check: CheckBox = view.findViewById(R.id.actionCheck)
        private val text: TextView = view.findViewById(R.id.actionText)
        private val meta: TextView = view.findViewById(R.id.actionOwner)

        fun bind(row: FollowUpRows.Row) {
            val item = row.item
            val ticked = rows.isTicked(item)
            ModelText.show(text, item.task)
            ModelText.show(meta, row.meta)
            meta.visibility = View.VISIBLE
            // Off first: a recycled box would tick off the item it showed before.
            check.setOnCheckedChangeListener(null)
            check.isChecked = ticked
            showTicked(ticked)
            check.setOnCheckedChangeListener { _, checked ->
                if (!checked) return@setOnCheckedChangeListener
                completeItem(item)
                showTicked(true)
            }
            itemView.setOnLongClickListener {
                startActivity(
                    Intent(this@FollowUpsActivity, MeetingDetailActivity::class.java)
                        .putExtra(MeetingDetailActivity.EXTRA_MEETING_ID, item.meetingId)
                )
                true
            }
            A11y.labelLongClick(itemView, getString(R.string.a11y_open_meeting))
        }

        /** Struck through and faded, with its box off, or as any open item. */
        private fun showTicked(ticked: Boolean) {
            text.paintFlags = if (ticked) {
                text.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            } else {
                text.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }
            text.alpha = if (ticked) 0.55f else 1f
            meta.alpha = text.alpha
            check.isEnabled = !ticked
        }
    }

    /**
     * Marks the item done in the owning meeting, as one locked
     * read-modify-write on [loader] (CompleteActionItem): a load and a save
     * of its own on the main thread could put back an older copy over a
     * summary or transcript written in between, and froze the list while a
     * long meeting was parsed and rewritten.
     */
    private fun completeItem(item: FollowUpRows.Item) {
        // Out of Share and Export at once, before the write lands.
        rows.tick(item)
        val app = applicationContext
        loader.execute {
            if (CompleteActionItem.markDone(store, item.meetingId, item.index, item.task)) {
                Reminders.cancelActionItem(app, item.meetingId, item.task)
            }
        }
    }

    companion object {
        /**
         * How many open items a report is given: more than it holds, however
         * short they are (AiReportFormat.TEXT_CAP). A library restored from a
         * backup can have far more, and a text of all of them can take more
         * memory than there is.
         */
        internal const val REPORTED_ITEMS = 1_000

        /**
         * The meetings with an item not done, newest first, read with
         * their titles, dates, items and notice fields one at a time: the
         * only ones this screen shows or exports, in the order the full
         * listing gave them. Worker threads only.
         */
        private fun withOpenItems(store: MeetingStore): List<Meeting> =
            withOpenItems { visit ->
                store.forEachPartial(MeetingStore.ACTION_FIELDS + MeetingStore.NOTICE_FIELDS, visit)
            }

        /**
         * The meetings [scan] hands over (each with its file's place in the
         * listing, as MeetingStore.forEachPartial gives them) that have an
         * item not done, newest first in the order the full listing gave
         * them (MeetingFiles.listingOrder), each with its title as a list
         * can show it (LibraryCards.shortTitle): a row, and a line of what
         * is shared or exported, repeats it for every item. Pure apart from
         * [scan]; unit-tested.
         */
        internal fun withOpenItems(scan: ((Meeting, Int) -> Unit) -> Unit): List<Meeting> {
            val found = ArrayList<Pair<Meeting, Int>>()
            scan { meeting, index ->
                if (meeting.actionItems.any { !it.done }) {
                    meeting.title = LibraryCards.shortTitle(meeting.title)
                    found.add(meeting to index)
                }
            }
            found.sortWith(com.meetily.mobile.data.MeetingFiles.listingOrder({ it.first.createdAtMs }, { it.second }))
            return found.map { it.first }
        }

        /**
         * The open items of [meetings], newest meetings first, leaving out
         * those ticked off on this screen ([completed]) whose write may not
         * have been read back yet.
         */
        internal fun openItemsOf(
            meetings: List<Meeting>,
            completed: Set<FollowUpRows.Item>
        ): List<TaskExport.Item> {
            val out = mutableListOf<TaskExport.Item>()
            for (meeting in meetings) {
                for ((index, item) in meeting.actionItems.withIndex()) {
                    if (item.done || FollowUpRows.Item(meeting.id, index, item.task) in completed) continue
                    out.add(
                        TaskExport.Item(item.task, item.owner, item.remindAtMs, meeting.title)
                    )
                }
            }
            return out
        }
    }
}
