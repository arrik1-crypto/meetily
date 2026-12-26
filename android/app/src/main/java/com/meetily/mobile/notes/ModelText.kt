package com.meetily.mobile.notes

import android.os.Build
import android.widget.TextView

/** Puts text a model may have written into a view whose text can be selected or edited. */
internal object ModelText {

    /** The longest row [hasLongRow] lets pass; nothing people write comes near it. */
    private const val MAX_ROW = 1000

    /**
     * Shows [text] in [view]. Android 15 and later lay out selectable text by
     * the ink of its glyphs, and for a long row of emoji with nothing between
     * them that takes far longer than the row's length explains, while the
     * screen waits. Such a text is laid out by its glyphs' widths instead, as
     * before Android 15. It can be selected all the same, and every other
     * text is left alone.
     */
    fun show(view: TextView, text: CharSequence) {
        if (Build.VERSION.SDK_INT >= 35 && hasLongRow(text)) view.useBoundsForWidth = false
        view.text = text
    }

    /**
     * True when more than [MAX_ROW] characters of [text] in a row are neither
     * letters, digits nor white space, each of which ends a row of emoji.
     */
    fun hasLongRow(text: CharSequence): Boolean {
        var row = 0
        for (c in text) {
            row = if (c.isLetterOrDigit() || c.isWhitespace()) 0 else row + 1
            if (row > MAX_ROW) return true
        }
        return false
    }
}
