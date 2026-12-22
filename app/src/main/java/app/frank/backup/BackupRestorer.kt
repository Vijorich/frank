package app.frank.backup

import androidx.room3.withWriteTransaction
import app.frank.backup.BackupRestorer.normalizedNutrition
import app.frank.chatvm.ChatSettingsSnapshot
import app.frank.containedFile
import app.frank.household.HouseholdRestoreSnapshot
import app.frank.household.MenuPlanSlotStatus
import app.frank.nutrition.MealItem
import app.frank.nutrition.NutritionBackup
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionRestoreSnapshot
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.sortedByLoggedAt
import app.frank.nutrition.sortedByLoggedAtDescending
import app.frank.personas.PersonaStore
import app.frank.progressphotos.ProgressPhotoStore
import app.frank.writeSynced
import timber.log.Timber
import java.io.File
import java.time.Instant

internal data class RestoreOutcome(
    val chatPhotosRestored: Boolean,
    val progressPhotosRestored: Boolean,
) {
    val photosComplete: Boolean get() = chatPhotosRestored && progressPhotosRestored
}

internal object BackupRestorer {

    /** Marker in the files dir, next to the chat and progress photo roots: a restore
     *  whose photo swaps or prefs tail may not have finished. Written right after the
     *  DB commit, before the first swap, and deleted last; [finishInterruptedRestore]
     *  resolves it at the next launch. No destructive swap (chat OR progress photos)
     *  runs without this marker — without the recovery anchor a half-finished swap
     *  would be unrecoverable. */
    internal const val RESTORE_MARKER = "restore-in-progress"

    /** The chat photo root under [filesDir]. Single source of truth for its name: a
     *  mismatch between construction sites would make an interrupted restore park or
     *  wipe the wrong directory. */
    fun chatPhotosRoot(filesDir: File): File = File(filesDir, "chats")

    /** Deterministic siblings of the chat photo root: the backup's photos are staged in
     *  [PHOTOS_NEW] before the commit and swapped over the root afterwards, while the old
     *  root parks in [PHOTOS_OLD] until the swap is done. Deterministic names make an
     *  interrupted swap unambiguous to finish. */
    internal const val PHOTOS_NEW = "photos.new"
    internal const val PHOTOS_OLD = "photos.old"

    /**
     * Applies a parsed export to every domain.
     *
     * Crash windows, in order (the marker in the files dir is the recovery anchor):
     *  - before the DB commit: nothing is committed and no marker exists — a failure
     *    deletes the staged PHOTOS_NEW dir here, and process death leaves it inert
     *    ([finishInterruptedRestore] sweeps it at the next launch).
     *  - commit → marker: DB restored, photos and prefs untouched — the tiny window this
     *    design accepts (the marker is written immediately after the commit).
     *  - marker → photos swapped (chat AND progress): [finishInterruptedRestore] finishes
     *    (or rolls back) each swap at the next launch, so both corpora end up
     *    consistent with the restored DB again.
     *  - photos swapped → marker deleted (prefs included): the tail finishes at the next
     *    launch except the prefs, which are idempotent setters that cannot join the Room
     *    transaction and are simply re-applied by any re-restore.
     *
     * Degraded states (the DB is still fully restored):
     *  - a failed photo copy during staging (ENOSPC) keeps the EXISTING photo corpus and
     *    drops the staged one — nothing the user had is lost, and the returned
     *    [RestoreOutcome] tells the UI that photos are incomplete.
     *  - a failed marker write skips both photo swaps for the same reason and is
     *    reported the same way.
     */
    suspend fun restore(
        parsed: ParsedFullBackup,
        sources: FullBackupSources,
        midRestoreFault: (() -> Unit)? = null,
    ): RestoreOutcome {
        // Loading must beat adoption, or the loader would clobber the restored read-model.
        sources.awaitReady()
        // Resolved after the loads: the production sources bind this lazily to
        // AppStartup.database, which only exists once startup finished opening it.
        val db = requireNotNull(sources.database) { "FullBackupSources without a database" }
        // Quiesce every writer for the WHOLE restore window: flush() only drains writes
        // scheduled before it, so a debounced write landing mid-restore would fire after
        // the commit and overwrite restored rows with the pre-restore read-model, while
        // an eager write (ChatStore/PersonaStore persist under their own locks) would be
        // wiped by the transaction or resurrect pre-restore rows after the adopt.
        // Suspended eager stores fail fast; deferred writes resume against the restored
        // model.
        sources.suspendWrites()
        try {
            // Debounced writes must land before the restore transaction: a late
            // writePending would otherwise overwrite restored rows with the pre-restore
            // read-model.
            sources.nutritionStore.flush()
            sources.householdStore.flush()
            sources.healthProfileStore.flush()
            val backup = parsed.backup
            val nutrition = normalizedNutrition(backup)
            // Dangling cross-references are normalized BEFORE the insert: exports
            // carry the in-memory model verbatim, and an FK violation on INSERT would
            // roll back the whole restore transaction.
            val household = backup.household?.let { normalizedHousehold(it) }
            // A backup always carries at least the seeded default persona (store load
            // reseeds an empty table); fall back to it so an empty entry still wipes.
            val personas = PersonaStore.normalizeDefault(backup.personas).ifEmpty {
                listOf(PersonaStore.defaultSeed())
            }

            // The backup's photos are copied into a fresh sibling dir BEFORE the
            // transaction: a failure up to the commit aborts cleanly with nothing
            // committed, and the post-commit swap is a rename instead of a per-photo
            // rewrite into the live root.
            val photosRoot = sources.chatStore.photosRoot
            val parent = requireNotNull(photosRoot.parentFile) { "photo root has no parent" }
            val newPhotos = File(parent, PHOTOS_NEW)
            // False when staging lost files: swapping would discard the originals along
            // with the failed copies, so the existing corpus must stay as it is.
            var photosReady = true
            try {
                // Recreated from scratch: a leftover from an aborted restore is discarded.
                newPhotos.deleteRecursively()
                newPhotos.mkdirs()
                if (stagePhotos(parsed.photoFiles, newPhotos) > 0) {
                    photosReady = false
                    newPhotos.deleteRecursively()
                }

                // Everything, chats included, is wiped and written inside ONE transaction:
                // wiping chats in a separate committed step before it would destroy them
                // permanently if this transaction rolled back. Each domain writes its own
                // tables through its store; the transaction and the order stay here.
                db.withWriteTransaction<Unit> {
                    sources.nutritionStore.writeRowsIn(nutrition)

                    midRestoreFault?.invoke()

                    if (household != null) {
                        sources.householdStore.writeRowsIn(household)
                        midRestoreFault?.invoke()
                    }
                    backup.healthProfile?.let { profile ->
                        sources.healthProfileStore.writeRowIn(profile)
                    }

                    sources.personaStore.writeRowsIn(personas)

                    midRestoreFault?.invoke()

                    sources.chatStore.writeRowsIn(backup.chats)
                }
            } catch (t: Throwable) {
                // Nothing was committed (or it rolled back): drop the staged photos so a
                // failure leaves the app exactly as it was.
                newPhotos.deleteRecursively()
                throw t
            }

            sources.nutritionStore.adopt(nutrition)
            household?.let { h -> sources.householdStore.adopt(h) }
            backup.healthProfile?.let { sources.healthProfileStore.adopt(it) }
            sources.personaStore.adopt(personas)
            sources.chatStore.adopt(backup.chats.map { it.session })

            // Tail — marker first, marker deleted last: from here a crash is repaired
            // at the next launch by finishInterruptedRestore (chat-photo swap,
            // progress-photo swap, leftovers). The marker anchors BOTH corpora, and
            // no destructive swap runs without it.
            val marker = File(parent, RESTORE_MARKER)
            val anchored = runCatching { marker.writeSynced(Instant.now().toString()) }
                .onFailure { Timber.e(it, "BackupRestorer: restore marker not written") }
                .isSuccess
            if (!anchored) {
                // Failed marker write (ENOSPC/EIO, or a directory at the path): leave no
                // half-written anchor behind. Both swaps below are skipped without one.
                marker.delete()
            }

            // Progress photos are a separate file corpus; the backup replaces it like
            // every domain. Its swap parks the live corpus in progress_photos.old
            // before promoting progress_photos.new, so an unanchored swap could strand
            // the corpus — skip it when the marker could not be written (existing
            // photos kept, reported incomplete).
            val progressPhotosRestored = anchored &&
                sources.progressPhotoStore.replaceAll(parsed.progressPhotoFiles)
            if (!progressPhotosRestored) {
                if (anchored) {
                    Timber.e("BackupRestorer: progress photo restore failed; existing photos kept")
                } else {
                    Timber.e("BackupRestorer: progress photo swap skipped, no recovery anchor")
                }
            }

            var swapped = false
            val chatSwapSettled = when {
                !anchored -> {
                    // No recovery anchor: leave the corpus alone and drop the staging.
                    Timber.e("BackupRestorer: photo swap skipped, no recovery anchor")
                    newPhotos.deleteRecursively()
                    true
                }

                !photosReady -> {
                    // Staging lost files: swapping would discard the originals.
                    newPhotos.deleteRecursively()
                    true
                }

                else -> {
                    swapped = swapPhotoRoots(photosRoot, newPhotos, File(parent, PHOTOS_OLD))
                    if (swapped) {
                        File(parent, PHOTOS_OLD).deleteRecursively()
                    } else {
                        // Log and carry on like a failed photo write; the marker stays behind so
                        // finishInterruptedRestore completes (or cleans up) the swap next launch.
                        Timber.e("BackupRestorer: photo directory swap failed")
                    }
                    swapped
                }
            }

            backup.settings?.let { settings ->
                sources.reminderStore.restore(settings.reminders)
                sources.uiPrefs.replaceAll(settings.ui)
                sources.contextSettings.replaceAll(settings.context)
                // New archives carry the complete chat snapshot; a legacy archive
                // (chat == null) only carried systemPromptEnabled, so restoring it
                // resets the device's other chat personalization fields to defaults
                // instead of keeping stale local values from a different device.
                if (settings.chat != null) {
                    sources.chatSettings.replaceAll(settings.chat)
                } else {
                    sources.chatSettings.replaceAll(
                        ChatSettingsSnapshot(systemPromptEnabled = settings.systemPromptEnabled)
                    )
                }
                // Known limitation: the restored ModelRef is NOT validated against
                // the installed connections — connections live in ProviderStore/the
                // vault and are not part of the backup, so a restore onto a device
                // (or after a vault wipe) where connId is missing leaves a dangling
                // selection. There is no registry access here to validate against;
                // the user-visible recovery is simply re-picking a model, which
                // replaces the dangling ref. Accepted tradeoff, not a bug to chase.
                // Both settings are replaced unconditionally: the backup is the
                // whole truth ("Your current data will be replaced by the backup"),
                // so a null modelSelection clears the local pick instead of keeping
                // it. No fallback for archives written before these fields existed
                // (no users, no compat shims).
                sources.modelSelection.set(settings.modelSelection)
                sources.healthConnectPrefs.autoSync = settings.healthConnectAutoSync
                sources.healthConnectPrefs.exportEnabled = settings.healthConnectExport
                // One-way: an archive whose onboarding was never finished cannot
                // un-complete the local wizard (re-running it would endanger the
                // restored weight history — the exact collapse D1 guards against).
                if (settings.onboardingDone) sources.setOnboardingDone()
            }
            // Persona selection is restored after both the personas were adopted and
            // the settings tail landed: an id that exists in the restored list wins,
            // otherwise (including legacy archives with no field) the restored default
            // persona is selected so a stale id can never outlive its row.
            val restoredConfig = backup.settings
            val restoredSelection = restoredConfig?.personaSelection
                ?.takeIf { id -> personas.any { it.id == id } }
                ?: sources.personaStore.getDefault().id
            sources.personaRepo.select(restoredSelection)
            if (anchored && chatSwapSettled && progressPhotosRestored) marker.delete()
            return RestoreOutcome(
                chatPhotosRestored = photosReady && anchored && swapped,
                progressPhotosRestored = progressPhotosRestored,
            )
        } finally {
            sources.resumeWrites()
        }
    }

    /** Copies the staged photo files into [target] (a fresh dir) before the commit; rel
     *  paths mirror the store layout. Returns the number of files that failed to copy —
     *  any failure (a rejected unsafe path included) means the staging is incomplete,
     *  and the caller must not swap it over the live root or the originals would be
     *  discarded along with the failed copies. */
    internal fun stagePhotos(photoFiles: Map<String, File>, target: File): Int {
        var failed = 0
        // Resolved once for the whole loop (up to 20k entries).
        val targetCanonical = runCatching { target.canonicalPath }
            .getOrElse {
                Timber.w(
                    it,
                    "BackupRestorer: photo root canonical resolution failed"
                ); return photoFiles.size
            }
        for ((rel, staged) in photoFiles) {
            // Path traversal AND absolute-path escapes are dropped before anything is
            // written — but still counted: a dropped photo leaves the staging
            // incomplete exactly like a failed copy.
            val out = containedFile(target, targetCanonical, rel)
            if (out == null) {
                failed++
                Timber.w(
                    "BackupRestorer: rejected unsafe photo path %s; counted as a staging failure",
                    rel
                )
                continue
            }
            out.parentFile?.mkdirs()
            try {
                staged.copyTo(out, overwrite = true)
            } catch (e: Exception) {
                out.delete()
                failed++
                Timber.e(e, "BackupRestorer: failed to stage chat photo %s", rel)
            }
        }
        return failed
    }

    /** Parks [photosRoot] into [oldPhotos] and promotes [newPhotos] over it. When the
     *  promotion fails the parked corpus is renamed straight back, so the live root is
     *  never missing (the marker + [PHOTOS_NEW] still let [finishInterruptedRestore]
     *  finish the swap at the next launch). */
    internal fun swapPhotoRoots(photosRoot: File, newPhotos: File, oldPhotos: File): Boolean {
        oldPhotos.deleteRecursively()
        if (photosRoot.exists() && !photosRoot.renameTo(oldPhotos)) return false
        if (newPhotos.renameTo(photosRoot)) return true
        if (!photosRoot.exists()) oldPhotos.renameTo(photosRoot)
        return false
    }

    /** Finishes a restore that died after the DB commit: completes the photo-directory
     *  swap when [PHOTOS_NEW] (chat) or `progress_photos.new` (progress) is still
     *  pending, rolls a parked corpus back when promotion never ran, clears the
     *  leftovers and the marker. The marker is derived from [photosRoot]'s parent —
     *  the same dir both swap sibling sets live in. Without a marker the siblings are
     *  pre-commit leftovers (staged, never committed) and are swept. A normal launch
     *  is a cheap no-op.
     *
     *  Runs before any store load, so neither photo corpus can be listed while an
     *  interrupted swap still hides it. */
    fun finishInterruptedRestore(photosRoot: File) {
        val parent = photosRoot.parentFile ?: return
        val marker = File(parent, RESTORE_MARKER)
        val anchored = marker.exists()
        val chatSettled = finishSwap(
            root = photosRoot,
            pending = File(parent, PHOTOS_NEW),
            parked = File(parent, PHOTOS_OLD),
            anchored = anchored,
        )
        val progressDir = ProgressPhotoStore.DIRECTORY_NAME
        val progressSettled = finishSwap(
            root = File(parent, progressDir),
            pending = File(parent, progressDir + ProgressPhotoStore.STAGING_SUFFIX),
            parked = File(parent, progressDir + ProgressPhotoStore.OLD_SUFFIX),
            anchored = anchored,
        )
        if (anchored && chatSettled && progressSettled) marker.delete()
    }

    /**
     * Resolves the `pending`/`parked` swap of one photo corpus rooted at [root].
     * With an anchor a pending promotion is finished (or the parked corpus rolled
     * back when the promotion never ran); without one the siblings are pre-commit
     * leftovers and are reclaimed (a parked corpus is rolled back rather than deleted
     * if it is the only copy). Returns true when the corpus is settled, false when a
     * later launch must retry — the caller keeps the marker in that case.
     */
    private fun finishSwap(root: File, pending: File, parked: File, anchored: Boolean): Boolean {
        if (!anchored) {
            pending.deleteRecursively()
            if (!root.exists() && parked.isDirectory && !parked.renameTo(root)) {
                Timber.e(
                    "BackupRestorer: orphaned photo corpus could not be restored from %s",
                    parked.name
                )
                return false
            }
            parked.deleteRecursively()
            return true
        }
        if (!root.exists() && parked.isDirectory && !pending.isDirectory) {
            // The promotion never ran (or its rename and the rollback both failed):
            // put the parked corpus back before sweeping anything.
            if (!parked.renameTo(root)) {
                Timber.e(
                    "BackupRestorer: parked photo root could not be restored; it stays in %s",
                    parked.name
                )
                return false
            }
        }
        if (pending.isDirectory) {
            // Park the live root first (like swapPhotoRoots): deleting it outright would
            // destroy photos taken after the crash if the promotion rename then failed.
            parked.deleteRecursively()
            if (root.exists() && !root.renameTo(parked)) {
                Timber.e("BackupRestorer: interrupted photo swap could not park the live root")
                return false
            }
            if (!pending.renameTo(root)) {
                // Keep the marker and retry at the next launch; the parked corpus is
                // renamed straight back so nothing the user has is missing meanwhile.
                Timber.e("BackupRestorer: interrupted photo swap could not be finished")
                if (parked.exists() && !parked.renameTo(root)) {
                    Timber.e(
                        "BackupRestorer: parked photo root could not be restored; it stays in %s",
                        parked.name
                    )
                    return false
                }
                return false
            }
        }
        parked.deleteRecursively()
        return true
    }

    /** The measurement count a restore will actually write. The restore-confirm
     *  dialog counts through this so the stated blast radius cannot drift from
     *  [normalizedNutrition]. */
    internal fun restoredMeasurementCount(n: NutritionBackup): Int = n.measurements.size

    private fun normalizedNutrition(backup: FullBackup): NutritionRestoreSnapshot {
        val n = backup.nutrition
        val meals = n.meals.sortedByLoggedAt { it.loggedAtIso }
        val mealIds = meals.mapTo(mutableSetOf()) { it.id }
        return NutritionRestoreSnapshot(
            // Sorted by parsed instant, never by the raw ISO string: same-minute
            // entries mis-order lexicographically (see Tz.sortByLoggedAt).
            meals = meals,
            mealItems = n.mealItems
                .filter { it.mealId in mealIds }
                .sortedWith(compareBy(MealItem::mealId, MealItem::sortIndex)),
            water = n.water.sortedByLoggedAt { it.loggedAtIso },
            measurements = n.measurements.sortedByLoggedAt { it.loggedAtIso },
            goals = n.goals ?: NutritionGoals(),
            settings = n.settings ?: NutritionSettings(),
            memory = n.memory.mapNotNull { m ->
                NutritionRepository.normalizeMemoryText(m.text)?.let { t -> m.copy(text = t) }
            }.sortedByLoggedAtDescending { it.createdAtIso },
        )
    }

    /**
     * The household backup with every cross-reference made insertable. Menu-plan
     * slots keep their row and only a dangling reference is nulled (the entities'
     * ON DELETE SET NULL semantics — the slot survives, its content dangles);
     * shopping items whose product is absent are dropped instead (productId is
     * non-nullable and the item's display name lives on the product row, so an
     * item without its product is meaningless).
     */
    internal fun normalizedHousehold(raw: HouseholdBackup): HouseholdRestoreSnapshot {
        val productIds = raw.products.mapTo(mutableSetOf()) { it.id }
        val recipeIds = raw.recipes.mapTo(mutableSetOf()) { it.id }
        val droppedItems = raw.shoppingItems.count { it.productId !in productIds }
        if (droppedItems > 0) {
            Timber.w(
                "BackupRestorer: dropping %d shopping items whose product is not in the backup",
                droppedItems,
            )
        }
        val usedIds = mutableSetOf<String>()
        val restoredPlan = raw.menuPlan.mapIndexed { index, slot ->
            val cleaned = slot.copy(
                recipeId = slot.recipeId?.takeIf { it in recipeIds },
                productId = slot.productId?.takeIf { it in productIds },
                completedAtIso = slot.completedAtIso ?: slot.updatedAtIso.takeIf {
                    slot.status == MenuPlanSlotStatus.COMPLETED
                },
            )
            val id = cleaned.id.takeIf { it.isNotBlank() && usedIds.add(it) }
                ?: generateSequence(index) { it + 1 }
                    .map { "restored:${cleaned.date}:${cleaned.slot.name}:$it" }
                    .first { usedIds.add(it) }
            cleaned.copy(id = id)
        }
        return HouseholdRestoreSnapshot(
            products = raw.products,
            shoppingItems = raw.shoppingItems.filter { it.productId in productIds },
            recipes = raw.recipes,
            menuPlan = restoredPlan,
        )
    }
}
