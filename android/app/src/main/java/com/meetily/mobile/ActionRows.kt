package com.meetily.mobile

import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView

/** Action item rows built all at once, while their screen opens. */
internal object ActionRows {

    /**
     * How many items get a row. 300 rows take a fraction of a second,
     * thousands many seconds, and a meeting saved by an older version can
     * hold that many. The first items get them, so a row's place is its
     * item's place in the stored list. The others stay in the meeting, its
     * exports and its reminders.
     */
    const val MAX = 300

    /** Ends [list] with how many items have no row; nothing when [more] is not above 0. */
    fun addMore(list: LinearLayout, more: Int) {
        if (more <= 0) return
        val line = LayoutInflater.from(list.context)
            .inflate(R.layout.item_action_more, list, false) as TextView
        line.text = list.resources.getQuantityString(R.plurals.action_items_more, more, more)
        list.addView(line)
    }
}
