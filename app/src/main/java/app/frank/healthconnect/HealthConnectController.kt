package app.frank.healthconnect

interface HealthConnectController {
    val prefs: HealthConnectPrefsPort

    /** Opt-in menstrual-cycle context (period starts from Health Connect). */
    val cycle: CycleTrackingPort

    fun availability(): HealthConnectAvailability

    /** Null = unknown (unavailable / failed check), empty = genuinely nothing granted. */
    suspend fun grantedPermissions(): Set<String>?

    suspend fun syncNow(): HealthConnectSync.SyncResult

    /** Deletes the imported entries through [remove] and resets the sync state
     *  (tokens, watermarks, history latch, auto-sync off) so the next sync is
     *  a full authoritative pass. Production serializes this with an in-flight
     *  pass; the default is for test doubles with no pass running. */
    suspend fun removeImportedEntries(remove: suspend () -> Unit) {
        remove()
        prefs.resetImportState()
    }

    fun openInStore()
}
