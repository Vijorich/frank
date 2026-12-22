package app.frank.benchmark

import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

/**
 * UI Automator helpers for driving the real app flows on the Gradle-managed device.
 *
 * The device runs en-US and the app's default strings are English, so text/desc
 * selectors are stable there. Compose testTags are not exposed as resource ids
 * (`testTagsAsResourceId` is not set on the app root), so text matching is the
 * only handle UiAutomator has. Read-only picker fields announce themselves as
 * "<label>: <value>", which is what the wizard steps below match.
 */
object FrankUiDriver {

    /** Navigation tab labels; on the compact GMD layout every tab shows one of these. */
    private val TABS = listOf("Chats", "Health", "Settings")

    private const val WIZARD_SKIP = "Skip this step"
    private const val WIZARD_NEXT = "Next"
    private const val WIZARD_START = "Start"
    private const val WIZARD_DONE = "Done"
    private const val SAVE = "Save"
    private const val NEW_CHAT = "New chat"

    // The goals step's suggestions refuse to run without weight, height, age, sex
    // and activity, and its Next stays disabled until they ran — so the walk fills
    // the profile sub-steps with the pickers' own defaults first (170 cm / 70 kg;
    // a birth date inside the 1..120 age window; a normal BMI seeds the direction).
    private const val BIRTH_YEAR = "1990"
    // The M3 day grid exposes whole-date labels ("Wednesday, November 15, 1990").
    private const val BIRTH_DAY_LABEL = "November 15, 1990"
    private const val SEX_OPTION = "Male"
    private const val ACTIVITY_OPTION = "Lightly active"

    // material3 1.5.0-rc01's a11y strings: the date picker's year toggle, and the
    // "Navigate to year <y>" description the year-list items carry (text is blank).
    private const val DATE_PICKER_YEAR_TOGGLE = "Activate to change the year"
    private const val YEAR_NAV_DESC = "Navigate to year "

    /** True when the navigation suite (i.e. the real app, past onboarding) is on screen. */
    fun onTabs(device: UiDevice): Boolean =
        TABS.any { findByTextOrDesc(device, it) != null }

    /**
     * Completes the onboarding wizard once per install. Later calls are cheap no-ops:
     * the navigation suite is already visible. The footer buttons advance the steps
     * ("Skip this step" exists on the Goals and Provider pages; the last page's action
     * is "Start"), and the goals step gates Next on [app.frank.nutrition.GoalSuggestions]
     * having all five profile inputs, so the walk fills them through the wizard UI:
     * birth date via the M3 date picker, sex and activity via their dropdowns, height
     * and weight accepted at the dialogs' own defaults.
     */
    fun completeOnboardingIfNeeded(device: UiDevice) {
        if (onTabs(device)) return
        // The setup block runs right after the first drawn frame; let the wizard settle.
        device.waitForIdle()
        pickBirthDate(device)
        pickMenuOption(device, "Biological sex", SEX_OPTION)
        tapWizardButton(device, WIZARD_NEXT, requireEnabled = true)
        acceptPickerDialog(device, "Height", WIZARD_DONE)
        acceptPickerDialog(device, "Weight", SAVE)
        pickMenuOption(device, "Activity level", ACTIVITY_OPTION)
        tapWizardButton(device, WIZARD_NEXT, requireEnabled = true)
        tapWizardButton(device, WIZARD_NEXT, requireEnabled = true)
        tapWizardButton(device, WIZARD_SKIP)
        tapWizardButton(device, WIZARD_NEXT, requireEnabled = true)
        tapWizardButton(device, WIZARD_START)
        // Start triggers the fade-through into the tabbed app.
        var waited = 0
        while (!onTabs(device)) {
            check(waited < 50) { "Onboarding finished but the tabs never appeared" }
            SystemClock.sleep(200)
            waited++
        }
        device.waitForIdle()
    }

    fun openTab(device: UiDevice, label: String) {
        // Tab switches recompose the bar mid-transition, and page headers can carry
        // the same label as a tab ("Health" hub header), so pick the lowest match:
        // the nav suite always hugs the screen edge.
        repeat(10) {
            try {
                val tab = findByTextOrDesc(device, label)?.let { lowestOnScreen(device, it) }
                if (tab != null) {
                    tapCenter(device, tab)
                    device.waitForIdle()
                    return
                }
            } catch (e: StaleObjectException) {
                // fall through to the retry
            }
            SystemClock.sleep(200)
        }
        throw IllegalStateException("Tab not found: $label")
    }

    /**
     * Taps the center of [node]'s visible bounds through `input tap`: the gesture
     * controller's tap landed on hub tiles without reaching the clickable surface,
     * while the shell's raw tap always hit-tests like a finger. `input tap` returns
     * before the event is even dispatched (waitForIdle cannot see it), so a settle
     * sleep follows every tap.
     */
    private fun tapCenter(device: UiDevice, node: UiObject2) {
        val bounds = node.visibleBounds
        device.executeShellCommand("input tap ${bounds.centerX()} ${bounds.centerY()}")
        SystemClock.sleep(400)
    }

    /** A tab is either a visible text label or an icon with a content description. */
    private fun findByTextOrDesc(device: UiDevice, value: String): UiObject2? =
        device.findObject(By.text(value)) ?: device.findObject(By.desc(value))

    /** The match whose center sits lowest: the nav suite hugs the screen edge, page
     *  headers with the same label sit higher. */
    private fun lowestOnScreen(device: UiDevice, node: UiObject2): UiObject2 {
        val text = node.text ?: return node
        var best = node
        var bestY = Int.MIN_VALUE
        for (candidate in device.findObjects(By.text(text))) {
            val bounds = candidate.visibleBounds
            val y = bounds.centerY()
            if (y > bestY) {
                bestY = y
                best = candidate
            }
        }
        return best
    }

    /** Matches a value whether the node carries it as text or as content description. */
    private fun findByTextOrDescContains(device: UiDevice, value: String): UiObject2? =
        device.findObject(By.textContains(value)) ?: device.findObject(By.descContains(value))

    /** Polls [findByTextOrDescContains] so freshly composed nodes are found reliably. */
    private fun waitForTextOrDescContains(device: UiDevice, value: String, timeoutMs: Long = 5_000): UiObject2? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            findByTextOrDescContains(device, value)?.let { return it }
            if (SystemClock.elapsedRealtime() > deadline) return null
            SystemClock.sleep(200)
        }
    }

    /**
     * Opens a chat and flings its transcript: the New-chat button creates one (the
     * fresh-install list is empty) and navigates straight into the transcript.
     * Populated history needs an LLM round-trip, which the driver cannot seed
     * deterministically, so the fling runs on the empty transcript — still
     * covering chat creation, the transcript screen and its scroll/fling path.
     * Leaving the chat drops it again (dropEmptyChatOnLeave), so every run and
     * every benchmark iteration walks an identical journey.
     */
    fun scrollChatTranscript(device: UiDevice) {
        val newChat = checkNotNull(findByTextOrDesc(device, NEW_CHAT)) { "New chat button not found" }
        newChat.click()
        device.waitForIdle()
        repeat(3) { swipeUp(device) }
        repeat(3) { swipeDown(device) }
        device.pressBack()
        device.waitForIdle()
    }

    /** Taps a text-labeled row (settings/hub stacks), scrolling to reveal it. The tap
     *  goes to the label itself: hit-testing reaches the row/tile around it, while
     *  climbing to a "clickable" ancestor can land on an unrelated wide container. */
    fun tapRow(device: UiDevice, text: String) {
        repeat(15) {
            try {
                val row = findByScrolling(device, By.text(text))
                if (row != null) {
                    tapCenter(device, row)
                    device.waitForIdle()
                    return
                }
            } catch (e: StaleObjectException) {
                // fall through to the retry
            }
            SystemClock.sleep(300)
        }
        throw IllegalStateException("Row not found: $text; screen: ${describeScreen(device)}")
    }

    /** Content-space fling helpers used by both benchmarks and profile generation. */
    fun swipeUp(device: UiDevice) {
        val cx = device.displayWidth / 2
        device.swipe(cx, device.displayHeight * 3 / 5, cx, device.displayHeight / 5, 15)
        device.waitForIdle()
    }

    fun swipeDown(device: UiDevice) {
        val cx = device.displayWidth / 2
        device.swipe(cx, device.displayHeight / 5, cx, device.displayHeight * 3 / 5, 15)
        device.waitForIdle()
    }

    // ---- onboarding walk ----

    /**
     * Sets the birth date through the M3 date picker: open the year list, scroll to
     * [BIRTH_YEAR], pick a fixed day, confirm. Only runs when the field is unset.
     */
    private fun pickBirthDate(device: UiDevice) {
        val field = findByScrolling(device, By.descContains("Date of birth: Not set")) ?: return
        clickableAncestor(field).click()
        val yearToggle = waitForNode(device, By.desc(DATE_PICKER_YEAR_TOGGLE))
            ?: throw IllegalStateException("Date picker did not open; screen: ${describeScreen(device)}")
        clickableAncestor(yearToggle).click()
        // The grid opens near the displayed year; scroll up (finger down) to 1990.
        // The year cells carry "Navigate to year <y>" on text or description.
        val anchor = waitForTextOrDescContains(device, YEAR_NAV_DESC)
            ?: throw IllegalStateException("Year list never appeared; screen: ${describeScreen(device)}")
        var maybeGrid: UiObject2? = anchor
        while (maybeGrid != null && !maybeGrid.isScrollable) maybeGrid = maybeGrid.parent
        val grid = checkNotNull(maybeGrid) { "Year list is not scrollable; screen: ${describeScreen(device)}" }
        // The year cells carry "Navigate to year <y>" as their text; the description
        // stays empty (verified on device), so every year lookup is text-based.
        var found: UiObject2? = null
        repeat(6) {
            if (found == null) {
                found = grid.scrollUntil(Direction.UP, Until.findObject(By.textContains(YEAR_NAV_DESC + BIRTH_YEAR)))
            }
        }
        val year = checkNotNull(found) {
            val visible = device.findObjects(By.textContains(YEAR_NAV_DESC))
                .mapNotNull { it.text ?: it.contentDescription }
                .take(12)
            "Birth year $BIRTH_YEAR never appeared in the year list; visible: ${visible.joinToString(" | ")}"
        }
        clickableAncestor(year).click()
        val day = waitForTextOrDescContains(device, BIRTH_DAY_LABEL)
            ?: throw IllegalStateException("Day grid did not return after picking the year; screen: ${describeScreen(device)}")
        clickableAncestor(day).click()
        val save = waitForNode(device, By.text(SAVE))
            ?: throw IllegalStateException("Date picker Save not found; screen: ${describeScreen(device)}")
        clickableAncestor(save).click()
        device.waitForIdle()
        verifySet(device, "Date of birth")
    }

    /**
     * Picks [option] in the dropdown behind the "[label]:" field; no-op when set.
     * The blank value's wording varies per field ("Not set", "Prefer not to say"),
     * so the field is matched by its label prefix and "already set" by the option.
     */
    private fun pickMenuOption(device: UiDevice, label: String, option: String) {
        val field = findByScrolling(device, By.descContains("$label:")) ?: return
        if (field.contentDescription?.contains(option) == true) return
        // A dead tap can leave the menu open with nothing selected, and while the
        // popup window is active the field is invisible to the single-window search —
        // so success is judged by the menu closing, then by the field itself.
        var attempts = 0
        while (attempts < 3) {
            clickableAncestor(field).click()
            val item = waitForTextOrDescContains(device, option)
                ?: throw IllegalStateException("Menu did not offer $option for $label; screen: ${describeScreen(device)}")
            clickableAncestor(item).click()
            var waited = 0
            while (waited < 15) {
                if (device.findObject(By.text(option)) == null && device.findObject(By.desc(option)) == null) break
                SystemClock.sleep(200)
                waited++
            }
            val current = device.findObject(By.descContains("$label:"))
            if (current?.contentDescription?.contains(option) == true) break
            attempts++
        }
        check(attempts < 3) { "$label never took a value from its menu; screen: ${describeScreen(device)}" }
        device.waitForIdle()
    }

    /** Confirms the picker dialog of the "<label>: Not set" field at its default value. */
    private fun acceptPickerDialog(device: UiDevice, label: String, confirmText: String) {
        val field = findByScrolling(device, By.descContains("$label: Not set")) ?: return
        clickableAncestor(field).click()
        val confirm = waitForNode(device, By.text(confirmText))
            ?: throw IllegalStateException("$label dialog did not open; screen: ${describeScreen(device)}")
        clickableAncestor(confirm).click()
        device.waitForIdle()
        verifySet(device, label)
    }

    /**
     * Taps a wizard footer button, waiting for it to appear and (optionally) for its
     * gate to lift — the goals step's Next only enables once its suggestions ran.
     */
    private fun tapWizardButton(device: UiDevice, label: String, requireEnabled: Boolean = false) {
        val deadline = SystemClock.elapsedRealtime() + 10_000
        while (true) {
            val target = findByTextOrDesc(device, label)?.let(::clickableAncestor)
            if (target != null && (!requireEnabled || target.isEnabled)) {
                target.click()
                device.waitForIdle()
                return
            }
            if (SystemClock.elapsedRealtime() > deadline) {
                throw IllegalStateException(
                    "Wizard button '$label' not found${if (requireEnabled) " (or never enabled)" else ""}; " +
                        "screen: ${describeScreen(device)}",
                )
            }
            SystemClock.sleep(200)
        }
    }

    /** Finds [selector], swiping the form content up a few times if it sits below the fold. */
    private fun findByScrolling(device: UiDevice, selector: BySelector): UiObject2? {
        repeat(4) {
            device.findObject(selector)?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                device.displayHeight * 3 / 5,
                device.displayWidth / 2,
                device.displayHeight / 3,
                20,
            )
            device.waitForIdle()
        }
        return device.findObject(selector)
    }

    /** Polls for [selector] so freshly composed dialogs and menus are found reliably. */
    private fun waitForNode(device: UiDevice, selector: BySelector, timeoutMs: Long = 5_000): UiObject2? {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            device.findObject(selector)?.let { return it }
            if (SystemClock.elapsedRealtime() > deadline) return null
            SystemClock.sleep(200)
        }
    }

    /**
     * Compose exposes a label as a non-clickable child of its button; tapping the
     * nearest clickable ancestor reaches the control itself.
     */
    private fun clickableAncestor(node: UiObject2): UiObject2 {
        var target: UiObject2 = node
        while (!target.isClickable && target.parent != null) {
            target = target.parent
        }
        return target
    }

    /** Visible texts and descriptions, for stuck-driver diagnostics. */
    private fun describeScreen(device: UiDevice): String {
        val texts = device.findObjects(By.textContains("")).take(12).map { it.text ?: "" }
        val descs = device.findObjects(By.descContains("")).take(12).map { it.contentDescription ?: "" }
        return "texts: [${texts.joinToString(" | ")}] descs: [${descs.joinToString(" | ")}]"
    }

    /** Fails the walk loudly when a picker left its "<label>: Not set" field untouched. */
    private fun verifySet(device: UiDevice, label: String) {
        check(device.findObject(By.descContains("$label: Not set")) == null) {
            "$label stayed unset after the picker; screen: ${describeScreen(device)}"
        }
    }
}
