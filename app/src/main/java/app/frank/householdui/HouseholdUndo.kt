package app.frank.householdui

import app.frank.household.HouseholdRepository
import app.frank.ui.ScreenSnackbar
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * The journal window one announced action appended: [before] is the mark taken right
 * before the write, [after] the mark taken once it returned. Undo inverts exactly the
 * entries in (before, after], so a concurrent write that landed later (say a coach
 * change) is never rolled back by mistake. Plain data: the journal is session-only,
 * so a window means nothing after process death.
 */
data class JournalMarks(val before: Long, val after: Long)

internal fun journalMark(repo: HouseholdRepository): Long =
    repo.journal.value.maxOfOrNull { it.seq } ?: 0L

internal fun offerJournalUndo(
    snackbar: ScreenSnackbar,
    repo: HouseholdRepository,
    marks: JournalMarks,
    message: String,
    actionLabel: String,
    failedMessage: String,
    /** Extra reversible side effect undone with the same tap (e.g. the diary meal a
     *  log-and-complete wrote; the journal cannot roll that store back). */
    extraUndo: () -> Unit = {},
    /** Runs only after the journal rollback commits successfully. */
    onSuccess: () -> Unit = {},
    /** Removed data gets an indefinite Undo; additions keep the timed feedback. */
    destructive: Boolean = false,
) {
    val hasEntries = repo.journal.value.any { it.seq > marks.before && it.seq <= marks.after }
    if (!hasEntries) return
    val undo = {
        // Suspending rollback on the scope - never blocking the UI thread. Secondary
        // diary cleanup runs only AFTER the household rollback commits: a failed or
        // evicted rollback must not leave a deleted diary meal behind.
        snackbar.scope.launch {
            when (val result = repo.rollbackRange(marks.before, marks.after)) {
                is HouseholdRepository.RollbackResult.RolledBack -> {
                    extraUndo()
                    onSuccess()
                }
                HouseholdRepository.RollbackResult.BeyondWindow -> snackbar.show(failedMessage)
                is HouseholdRepository.RollbackResult.Failed -> {
                    Timber.e(result.cause, "HouseholdUndo: rollback failed")
                    snackbar.show(failedMessage)
                }
            }
        }
        Unit
    }
    if (destructive) {
        snackbar.destructiveUndo(message, actionLabel, undo)
    } else {
        snackbar.undo(message, actionLabel, undo)
    }
}
