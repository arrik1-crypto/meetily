package com.meetily.mobile

import com.meetily.mobile.security.EndpointFailures
import com.meetily.mobile.security.LlmEndpointException
import com.meetily.mobile.summarize.DigestOffer
import com.meetily.mobile.summarize.DigestOffer.Step
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The weekly digest and AI: with the private endpoint nothing is sent
 * before a tap beside a line that names the host. The rule ([DigestOffer])
 * and its wiring in DigestActivity.
 */
class DigestOfferTest {

    private val host = "ai.example"

    private fun step(
        useLlm: Boolean = true,
        known: Boolean = false,
        onDevice: Boolean = false,
        host: String? = this.host,
        tappedFor: String? = null,
        failed: Boolean = false
    ) = DigestOffer.step(useLlm, known, onDevice, host, tappedFor, failed)

    @Test
    fun withTheEndpointTheDigestWaitsForATap() {
        assertEquals(Step.OFFER, step())
        assertEquals(Step.WRITE, step(tappedFor = host))
        // It failed: the button is there again, and nothing starts by itself.
        assertEquals(Step.OFFER, step(failed = true))
    }

    @Test
    fun aTapSendsOnlyToTheHostItsLineNamed() {
        // The address was changed while the line was on screen: first the
        // line says the new one.
        assertEquals(Step.OFFER, step(host = "other.example", tappedFor = host))
        assertEquals(Step.UNAVAILABLE, step(host = null, tappedFor = host))
        // The device was chosen meanwhile: it writes, and sends nothing.
        assertEquals(Step.WRITE, step(onDevice = true, tappedFor = host))
    }

    @Test
    fun theDeviceWritesByItselfOnce() {
        assertEquals(Step.WRITE, step(onDevice = true))
        assertEquals(Step.WRITE, step(onDevice = true, host = null))
        assertEquals(Step.NOTHING, step(onDevice = true, failed = true))
    }

    @Test
    fun anAddressWithNoHostIsSaidOnce() {
        assertEquals(Step.UNAVAILABLE, step(host = null))
        assertEquals(Step.NOTHING, step(host = null, failed = true))
    }

    /** Every combination there is, against the two things that must hold. */
    @Test
    fun aNewDigestGoesToTheEndpointOnlyAfterATapForItsHost() {
        val yesNo = listOf(false, true)
        val hosts = listOf(null, host, "other.example")
        var written = 0
        for (useLlm in yesNo) for (known in yesNo) for (onDevice in yesNo) for (failed in yesNo) {
            for (now in hosts) for (tapped in hosts) {
                val step = step(useLlm, known, onDevice, now, tapped, failed)
                val case = "$useLlm $known $onDevice $failed $now $tapped"
                if (!useLlm) assertEquals(case, Step.NOTHING, step)
                // What is written, or being written, is shown and not asked for again.
                if (useLlm && known) assertEquals(case, Step.SHOW, step)
                if (step == Step.WRITE && !onDevice) {
                    written++
                    assertTrue(case, tapped != null && tapped == now)
                }
                // A line is shown only with a host to name.
                if (step == Step.OFFER) assertTrue(case, now != null && !onDevice)
            }
        }
        assertEquals(4, written)
    }

    // --- Wiring ------------------------------------------------------------------

    private fun file(path: String): String =
        listOf("src/main/$path", "app/src/main/$path").map(::File).firstOrNull { it.exists() }?.readText()
            ?: throw IllegalStateException("$path not found from ${File(".").absolutePath}")

    private fun String.count(part: String) = split(part).size - 1

    private fun String.function(name: String) =
        substringAfter("    private fun $name(").substringBefore("\n    }\n")

    @Test
    fun theScreenAsksTheModelOnlyWhereTheRuleSaysWrite() {
        val code = file("java/com/meetily/mobile/DigestActivity.kt")
        // One request, in write(), and one way there.
        assertEquals(1, code.count("LlmClient.digest("))
        val write = code.function("write")
        assertTrue(write.contains("LlmClient.digest(baseUrl, "))
        // The phone writes only while no recording, import or summary holds it.
        val busy = write.substringBefore("LlmClient.digest(")
            .substringAfter("if (engine.onDevice && !JobGate.canStartBatch()) {\n", "").substringBefore("\n        }\n")
        assertTrue(busy.endsWith("\n            return"))
        assertTrue(busy.contains("R.string.digest_llm_busy, "))
        val follow = code.function("followEngine")
        assertTrue(follow.contains("DigestOffer.Step.WRITE -> write(blocks, settings, baseUrl, engine)"))
        assertEquals("declared, and called once", 2, Regex("""\bwrite\(""").findAll(code).count())
        // The address the line names is the one the request goes to.
        assertEquals(1, code.count("llmBaseUrl"))
        assertTrue(follow.contains("val host = LocalNetworkUi.hostOf(baseUrl)"))
        assertTrue(follow.contains("getString(R.string.digest_write_ai_sends, host)"))
        // Only the button says there was a tap, and for the host shown then.
        assertEquals(1, code.count("tappedFor = it"))
        assertTrue(
            code.contains(
                "R.id.digestWriteButton).setOnClickListener {\n" +
                    "            offeredHost?.let { followEngine(tappedFor = it) }\n"
            )
        )
        // Back from Settings, the line follows what is chosen now.
        assertTrue(
            code.substringAfter("override fun onResume()").substringBefore("\n    }\n")
                .contains("if (offeredHost != null) followEngine()")
        )
    }

    @Test
    fun theRuleIsToldHowThingsStandAndTheButtonFollowsIt() {
        val code = file("java/com/meetily/mobile/DigestActivity.kt")
        // As soon as the week is read.
        assertTrue(code.contains("                week = blocks\n                followEngine()\n"))
        val follow = code.function("followEngine")
        // Told of a tap nobody made, or that the device answers when it does
        // not, the rule would have the week sent unasked.
        assertTrue(
            follow.contains(
                "val step = DigestOffer.step(\n" +
                    "            useLlm = settings.useLlm && settings.llmConfigured,\n" +
                    "            known = known != null,\n" +
                    "            onDevice = engine.onDevice,\n" +
                    "            host = host,\n" +
                    "            tappedFor = tappedFor,\n" +
                    "            failed = failed\n" +
                    "        )\n"
            )
        )
        assertTrue(follow.contains("offeredHost = host.takeIf { step == DigestOffer.Step.OFFER }\n"))
        assertTrue(follow.contains("if (offeredHost == null) View.GONE else View.VISIBLE\n"))
    }

    @Test
    fun aRunThatFailedStartsNothingByItself() {
        val show = file("java/com/meetily/mobile/DigestActivity.kt").function("show")
        // Not told that it failed, the rule would have the device write
        // again at once, fail again, and so on without end.
        assertEquals(1, show.count("followEngine("))
        val next = show.indexOf("followEngine(failed = true)")
        assertTrue(next > show.indexOf("} else {"))
        // The button is back only once no digest counts as being written.
        assertTrue(show.indexOf("writing = false\n                progress.visibility = View.GONE\n") in 0 until next)
    }

    @Test
    fun aDigestTheEndpointDidNotWriteSaysWhyBesideTheButton() {
        // What a failed run holds leads to the sentence that may be shown.
        val run = RetainedRun.Run<String> { throw LlmEndpointException("the server's words", "the fixed sentence") }
        run.run()
        val held = try { run.get(); null } catch (e: Exception) { e }
        assertEquals("the fixed sentence", held?.let { EndpointFailures.savedText(it) })

        val code = file("java/com/meetily/mobile/DigestActivity.kt")
        assertTrue(code.contains("failureOf(run)?.let { LocalNetworkUi.savedFailureText(this, it) }\n"))
        assertTrue(code.contains("try { run.get(); null } catch (e: Exception) { e }"))
        val offer = code.offer()
        assertTrue(offer, offer.contains("val why = runs.existing(blocks)?.let { whyNone(it) }\n"))
        // The line itself stays: it is what a tap is asked by.
        assertTrue(offer, offer.contains("val sends = getString(R.string.digest_write_ai_sends, host)\n"))
        assertTrue(offer, offer.contains("if (why == null) sends else \"\$why\\n\\n\$sends\",\n"))
        assertTrue(offer, offer.contains("announce = failed && why != null\n"))
    }

    private fun String.offer() =
        function("followEngine").substringAfter("DigestOffer.Step.OFFER -> {\n", "").substringBefore("\n            }\n")

    /**
     * A user who was elsewhere when the run failed, or who went to Settings
     * to do what the reason says, finds it when they come back.
     */
    @Test
    fun whyThereIsNoDigestStandsUntilTheNextTry() {
        // The run that failed is found again by its week, by the same screen
        // and by one re-created meanwhile, until another is started.
        val runs = RetainedRun<String, String>()
        val ended = java.util.concurrent.CountDownLatch(1)
        val failed = runs.start("this week", "digest-offer-test") { throw IllegalStateException("no digest") }
        failed.whenDone { ended.countDown() }
        assertTrue(ended.await(10, java.util.concurrent.TimeUnit.SECONDS))
        assertSame(failed, runs.existing("this week"))
        val next = runs.start("this week", "digest-offer-test") { "the digest" }
        assertSame(next, runs.existing("this week"))

        val code = file("java/com/meetily/mobile/DigestActivity.kt")
        // The line has one writer, which looks the run up each time: a way
        // back to the screen cannot leave the reason out.
        assertEquals(1, code.count("R.id.digestWriteSends"))
        assertTrue(code.offer().contains("findViewById(R.id.digestWriteSends),\n"))
        // Only a screen left for good lets go of a run, and of none that is
        // under way or wrote a digest.
        assertEquals(1, code.count("runs.forget("))
        assertTrue(
            code.substringAfter("override fun onDestroy()").substringBefore("\n    }\n")
                .contains("if (isFinishing) week?.let { if (knownRun(it) == null) runs.forget(it) }\n")
        )
    }

    @Test
    fun aRunUnderWayOrFinishedIsFoundAgainAndDoesNotHoldTheScreen() {
        val code = file("java/com/meetily/mobile/DigestActivity.kt")
        assertTrue(code.contains("private val runs = RetainedRun<List<Pair<String, String>>, Written>()"))
        assertTrue(code.contains("runs.existing(blocks)?.takeUnless { it.isDone && digestOf(it) == null }"))
        assertTrue(code.function("followEngine").contains("known = known != null,"))
        assertTrue(code.function("followEngine").contains("DigestOffer.Step.SHOW -> known?.let { show(it) }\n"))
        val show = code.function("show")
        // Named by the model that wrote it, not by the one chosen when it is shown again.
        assertTrue(
            show.contains(
                "generatedDigest = upgraded.text\n                    generatedModel = upgraded.modelKey\n"
            )
        )
        assertTrue(show.contains("detachRun = run.whenDone { done ->"))
        assertTrue(
            code.substringAfter("override fun onDestroy()").substringBefore("\n    }\n")
                .contains("detachRun?.invoke()")
        )
    }

    @Test
    fun theRunIsGivenWhatSettingsSayAndTheScreenWaitsForIt() {
        val write = file("java/com/meetily/mobile/DigestActivity.kt").function("write")
        // Local-only AI as it is set. The model's name is asked before the
        // run: within it, it would hold the screen, and could be the name of
        // another model than the one that wrote.
        assertTrue(
            write.trimEnd().endsWith(
                "        val apiKey = settings.llmApiKey\n" +
                    "        val model = settings.llmModel\n" +
                    "        val localOnly = settings.localOnlyLlm\n" +
                    "        val modelKey = AiReport.modelKey(this, engine)\n" +
                    "        show(runs.start(blocks, \"digest\") {\n" +
                    "            Written(LlmClient.digest(baseUrl, apiKey, model, localOnly, engine, blocks), modelKey)\n" +
                    "        })"
            )
        )
    }

    @Test
    fun aDigestThatCouldNotBeWrittenIsSaid() {
        val code = file("java/com/meetily/mobile/DigestActivity.kt")
        val said = "Toast.makeText(this, R.string.digest_llm_failed, Toast.LENGTH_SHORT)"
        // The run failed.
        assertTrue(
            code.function("show").substringAfter("} else {").trimStart()
                .startsWith("$said\n                        .show()\n")
        )
        // The address names no host, so there is no button either.
        assertTrue(
            code.function("followEngine").substringAfter("DigestOffer.Step.UNAVAILABLE ->").trimStart()
                .startsWith("$said.show()\n")
        )
    }

    /** Lines of a clinical or legal meeting bring its notice along, in the listing and in what AI makes of it. */
    @Test
    fun theNoticesStayWithTheDigestShownCopiedAndShared() {
        val code = file("java/com/meetily/mobile/DigestActivity.kt")
        for (lines in listOf(
            "            val notices = AiDisclaimers.texts(this, AiDisclaimers.union(meetings))\n" +
                "            digestNotices = notices\n",
            "            val local = AiDisclaimers.appendTo(listing, notices)\n",
            "                shareText = local\n                ModelText.show(digestView, local)\n" +
                "                DisclaimerViews.copyWithNotices(digestView) { digestNotices }\n"
        )) {
            assertTrue(lines, code.contains(lines))
        }
        assertTrue(
            code.function("show").contains(
                "val withNotices = AiDisclaimers.appendTo(upgraded.text, digestNotices)\n" +
                    "                    shareText = withNotices\n" +
                    "                    ModelText.show(digestView, withNotices)\n"
            )
        )
        assertEquals("by the listing and by the digest", 2, code.count(" shareText = "))
        assertTrue(code.contains("putExtra(Intent.EXTRA_TEXT, shareText)"))
    }

    @Test
    fun theOfferNamesTheHostAndIsHiddenUntilItIsMade() {
        val strings = file("res/values/strings.xml")
        val line = strings.substringAfter("<string name=\"digest_write_ai_sends\">").substringBefore("</string>")
        assertTrue(line.contains("%1\$s"))
        val layout = file("res/layout/activity_digest.xml")
        val offer = layout.substringAfter("android:id=\"@+id/digestWriteOffer\"").substringBefore(">")
        assertTrue(offer.contains("android:visibility=\"gone\""))
        assertFalse(line.contains("\n"))
        // A screen reader comes to the line before the button.
        val sends = layout.substringAfter("android:id=\"@+id/digestWriteSends\"").substringBefore("/>")
        assertTrue(sends.contains("android:accessibilityTraversalBefore=\"@id/digestWriteButton\""))
    }
}
