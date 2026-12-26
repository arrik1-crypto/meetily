package com.meetily.mobile

import com.meetily.mobile.data.PhotoSampling
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSamplingTest {

    @Test
    fun cropSampleKeepsBothSidesAtLeastRequested() {
        // 4000x3000 into a 252 px square: 4000/8=500, 3000/8=375, /16 -> 187 < 252.
        assertEquals(8, PhotoSampling.inSampleSize(4000, 3000, 252, 252))
        val s = PhotoSampling.inSampleSize(4000, 3000, 252, 252)
        assertTrue(4000 / s >= 252 && 3000 / s >= 252)
    }

    @Test
    fun smallImageIsNotSampled() {
        assertEquals(1, PhotoSampling.inSampleSize(200, 150, 252, 252))
        assertEquals(1, PhotoSampling.inSampleSizeToFit(800, 600, 1080, 2400))
    }

    @Test
    fun badInputFallsBackToOne() {
        assertEquals(1, PhotoSampling.inSampleSize(0, 3000, 252, 252))
        assertEquals(1, PhotoSampling.inSampleSize(4000, 3000, 0, 252))
        assertEquals(1, PhotoSampling.inSampleSizeToFit(-1, 3000, 1080, 2400))
    }

    @Test
    fun fitSampleOnlyNeedsTheTighterSide() {
        // 4000x3000 fitted into 1080x2400: the width limits (scale 0.27), so
        // 4000/2=2000 >= 1080 but 4000/4=1000 < 1080 and 3000/4=750 < 2400.
        assertEquals(2, PhotoSampling.inSampleSizeToFit(4000, 3000, 1080, 2400))
        // A panorama is sampled down by its long side, where crop sizing
        // would keep it at full width because its short side is small.
        assertEquals(1, PhotoSampling.inSampleSize(12000, 1500, 1080, 2400))
        assertEquals(8, PhotoSampling.inSampleSizeToFit(12000, 1500, 1080, 2400))
    }

    @Test
    fun aPictureOfAnyShapeIsDecodedSmallEnoughToDraw() {
        // Android up to 14 ends the app when it is to draw a larger bitmap.
        // Eight bytes a pixel, as for one with more than 8 bits a colour.
        val refusedAbove = 100L * 1024 * 1024
        fun bytes(w: Int, h: Int, sample: Int) =
            maxOf(w / sample, 1).toLong() * maxOf(h / sample, 1) * 8
        val odd = listOf(
            65_535 to 439, 335 to 65_535, 439 to 100_000, 1_000_000 to 671,
            1 to Int.MAX_VALUE, Int.MAX_VALUE to Int.MAX_VALUE
        )
        // The smallest that is refused, of 4096 pixels a row.
        assertTrue(bytes(4096, 3201, 1) > refusedAbove)
        assertEquals(2, PhotoSampling.withinLimit(4096, 3201, 1))
        // A thumbnail is 84dp square, on screens of density 2 to 4.
        for (side in listOf(168, 220, 252, 294, 336)) {
            for ((w, h) in odd) {
                val filling = PhotoSampling.inSampleSize(w, h, side, side)
                val sample = PhotoSampling.withinLimit(w, h, filling)
                assertTrue("$w x $h for $side: $sample", bytes(w, h, sample) <= refusedAbove)
            }
        }
        // The viewer, on phones, a tablet and a large monitor; the last
        // picture is the largest that is not sampled for that screen.
        for ((rw, rh) in listOf(1080 to 2400, 1440 to 3120, 1848 to 2960, 3840 to 2160)) {
            for ((w, h) in odd + (2 * rw - 1 to 2 * rh - 1)) {
                val filling = PhotoSampling.inSampleSizeToFit(w, h, rw, rh)
                val sample = PhotoSampling.withinLimit(w, h, filling)
                assertTrue("$w x $h in $rw x $rh: $sample", bytes(w, h, sample) <= refusedAbove)
            }
        }
    }

    @Test
    fun theLimitLeavesOrdinaryPicturesAlone() {
        val ordinary = listOf(
            4000 to 3000, 3120 to 4160, 8160 to 6120, 16_320 to 12_240,
            // A panorama, a screenshot and a long page.
            12_000 to 1500, 1080 to 2400, 1080 to 30_000
        )
        for ((w, h) in ordinary) {
            for (side in listOf(168, 252, 336)) {
                val filling = PhotoSampling.inSampleSize(w, h, side, side)
                assertEquals("$w x $h for $side", filling, PhotoSampling.withinLimit(w, h, filling))
            }
            for ((rw, rh) in listOf(1080 to 2400, 1440 to 3120, 1848 to 2960)) {
                val filling = PhotoSampling.inSampleSizeToFit(w, h, rw, rh)
                assertEquals("$w x $h in $rw x $rh", filling, PhotoSampling.withinLimit(w, h, filling))
            }
        }
    }

    @Test
    fun aPhotoOf16MillionPixelsIsSampledMoreOnlyInTheFullViewOfALargeTablet() {
        fun filling(rw: Int, rh: Int) = PhotoSampling.inSampleSizeToFit(4608, 3456, rw, rh)
        fun sample(rw: Int, rh: Int) = PhotoSampling.withinLimit(4608, 3456, filling(rw, rh))
        // Phones and one that unfolds, upright and on their side.
        for ((rw, rh) in listOf(1080 to 2400, 1440 to 3120, 1812 to 2176)) {
            assertEquals("$rw x $rh", filling(rw, rh), sample(rw, rh))
            assertEquals("$rh x $rw", filling(rh, rw), sample(rh, rw))
        }
        assertEquals(1, filling(2960, 1848))
        assertEquals(2, sample(2960, 1848))
        // Shown there at up to 2464 x 1848, and nearly as many are left.
        assertTrue(3456 / sample(2960, 1848) >= 1848 * 9 / 10)
    }

    @Test
    fun cacheIsASixteenthOfTheHeapWithAFloor() {
        assertEquals(16 * 1024, PhotoSampling.cacheSizeKb(256L * 1024 * 1024))
        assertEquals(1024, PhotoSampling.cacheSizeKb(1024L * 1024))
    }
}
