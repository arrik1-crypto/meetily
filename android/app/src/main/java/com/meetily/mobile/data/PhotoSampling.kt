package com.meetily.mobile.data

/** Pure sizing math for photo decodes, kept free of Android types for unit tests. */
object PhotoSampling {

    /**
     * The largest power-of-two sample size that still leaves both sides of a
     * [width] x [height] image at least [reqWidth] x [reqHeight] — so a
     * centre-cropped or fitted view never upscales. 1 for bad input.
     */
    fun inSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        if (width <= 0 || height <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var sample = 1
        while (width / (sample * 2) >= reqWidth && height / (sample * 2) >= reqHeight) {
            sample *= 2
        }
        return sample
    }

    /**
     * The largest power-of-two sample size that still covers the image when
     * it is scaled to fit inside [reqWidth] x [reqHeight] (a full-screen
     * viewer): only the tighter side has to stay at least the requested size,
     * so a panorama is not kept at full width. 1 for bad input.
     */
    fun inSampleSizeToFit(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        if (width <= 0 || height <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var sample = 1
        while (width / (sample * 2) >= reqWidth || height / (sample * 2) >= reqHeight) {
            sample *= 2
        }
        return sample
    }

    /**
     * The most pixels a picture is decoded to for a view: 104 million bytes
     * at the eight a pixel that more than 8 bits a colour take. Android up to
     * 14 refuses to draw a bitmap above 100 MB, which is 105 million bytes
     * (15 and later allow 150 MB), and throws while the screen draws, where
     * nothing can catch it: the app would end each time that photo came up.
     */
    private const val MAX_PIXELS = 13_000_000L

    /**
     * [sample], doubled until a [width] x [height] image has at most
     * [MAX_PIXELS] left. An ordinary photo has fewer already in a thumbnail
     * and in the full view of most phones. In that of a larger screen some,
     * such as one of 16 million pixels on a large tablet, are sampled once
     * more, which hardly shows. A picture hundreds of times longer than wide
     * fills a thumbnail only at its full size, and is shown less sharp
     * instead.
     */
    fun withinLimit(width: Int, height: Int, sample: Int): Int {
        var within = sample
        while (maxOf(width / within, 1).toLong() * maxOf(height / within, 1) > MAX_PIXELS) {
            within *= 2
        }
        return within
    }

    /** Thumbnail cache budget: 1/16 of the heap, in KiB, never below 1 MiB. */
    fun cacheSizeKb(maxMemoryBytes: Long): Int =
        (maxMemoryBytes / 1024L / 16L).coerceIn(1024L, Int.MAX_VALUE.toLong()).toInt()
}
