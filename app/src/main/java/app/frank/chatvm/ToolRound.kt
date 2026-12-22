package app.frank.chatvm

import app.frank.R
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.llm.ToolDef
import app.frank.models.ModelRef
import kotlinx.coroutines.CancellationException

internal class ToolRound(private val session: ChatRunManager.Session) {
    private val runtime get() = session.runtime
    private val strings get() = runtime.strings

    private val effModelRef: () -> ModelRef? =
        { runtime.modelSelection.current.value }

    private val effRegistryProvider: () -> Pair<ProviderConnection, ConnectionStatus>? =
        { runtime.registry.connectionFor(effModelRef()) }

    /** Vault reads block on keystore-backed prefs; [ConnectionRegistry.keyOf] hops to
     *  IO itself, so this lambda is safe on any dispatcher. */
    private val effApiKeyOf: suspend (String) -> String? =
        { id -> runtime.registry.keyOf(id) }

    /** Refresh failure is not fatal — resolveReadyBackend re-reads the status and
     *  reports the error — but cancellation must propagate or the turn cannot stop. */
    private val effRefreshConnection: suspend (String) -> Unit =
        { id ->
            try {
                runtime.registry.refresh(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

    private val effFirstConfiguredProvider: suspend () -> Pair<ProviderConnection, ConnectionStatus>? =
        {
            val r = runtime.registry
            try {
                // keyOf is suspend (it hops to IO for the vault read), so no suspend
                // lambda can be passed to firstOrNull/filter here: iterate instead.
                var configured: Pair<ProviderConnection, ConnectionStatus>? = null
                for (connection in r.connections.value) {
                    if (r.keyOf(connection.first.id) != null) {
                        configured = connection
                        break
                    }
                }
                configured
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    /** The kitchen toggle gates the executor, not just the definitions: with the
     *  group off the household executor is not reachable, so a hallucinated
     *  household call falls through to the unknown-tool error instead of executing.
     *  The nutrition subgroup toggles ([ToolGroups]) gate through [hiddenToolName] for
     *  the same reason. */
    val tools: ToolExecutorPort = session.toolsOverride ?: CompositeToolExecutor(
        nutrition = runtime.nutritionTools,
        nutritionRegistry = runtime.nutritionTools.registry,
        householdProvider = {
            runtime.householdTools.takeIf { runtime.chatSettings.householdTools.value }
        },
        hiddenToolName = ::hiddenByNameGroup,
    )

    private fun hiddenByNameGroup(name: String): Boolean {
        val settings = runtime.chatSettings
        return ToolGroups.isHidden(
            name,
            importExport = settings.importExportTools.value,
            healthReads = settings.healthReads.value,
            memoryEnabled = runtime.contextSettings.memoryContextEnabled.value,
        )
    }

    val toolDefs: () -> List<ToolDef> = session.toolDefsOverride ?: {
        // Every group is user-toggled: a user who never uses the kitchen or Health
        // Connect pays for fewer definitions on every round of every request. Read per
        // call - a toggle flipped mid-session must reach the next round. The same
        // assembly the context sheet counts (TurnRequest).
        TurnRequest.toolDefs(runtime)
    }

    val toolServerName: (String) -> String? = session.toolServerNameOverride ?: { n ->
        if (runtime.nutritionTools.registry.handles(n) || runtime.householdTools.registry.handles(n)) "local" else null
    }

    /** Why the last [resolveReadyBackend] failed: a Connected-but-model-missing failure
     *  never self-heals by a connection transition (only a model pick fixes it), while a
     *  connectivity failure may already have healed by the time the auto-retry waiter
     *  subscribes — the Connected write reaches the stateIn flow on a later dispatch. */
    internal var lastResolveWasModelMissing = false
        private set

    suspend fun resolveReadyBackend(
        model: () -> String?,
        /** One-tap failover override (failover MVP): when set, the turn dispatches
         *  against THIS provider+model instead of the selection. Explicit user
         *  action only — the auto-retry path never sets it. */
        override: ModelRef.Cloud? = null,
    ): ReadyBackend? {
        // The target provider for this resolve: the explicit failover override when
        // one was tapped, otherwise the global selection.
        val targetRef: ModelRef.Cloud? = override ?: (effModelRef() as? ModelRef.Cloud)
        val effRegistry = when {
            override != null -> ({ runtime.registry.connectionFor(override) })
            else -> effRegistryProvider
        }
        val effModel: () -> String? = if (override != null) {
            { override.modelId }
        } else {
            model
        }
        when (val r =
            session.loop.runner.resolveReadyBackend(effRegistry, effModel, effApiKeyOf)) {
            is TurnRunner.ResolveResult.Ready -> return r.backend
            TurnRunner.ResolveResult.CloudFallthrough -> {}
        }

        // Diagnose the TARGET provider first: a selected model must not be answered
        // by refreshing some other key-holding provider and reporting "pick a model"
        // while a model IS selected. Only a blank selection falls back to the first
        // configured provider (the "no model picked yet" path keeps its semantics).
        // The raw connections list, not connectionFor — that one only surfaces
        // Connected pairs, which is exactly the state a dead provider is not in.
        val selected = targetRef?.let { ref ->
            runtime.registry.connections.value.firstOrNull { (c, _) -> c.id == ref.connId }
        }
        val candidate = selected
            ?: if (override == null && effModelRef() == null) effFirstConfiguredProvider() else null
        if (candidate == null) {
            lastResolveWasModelMissing = false
            session.loop.error.value = if (override == null && effModelRef() == null) {
                strings.resolve(R.string.error_connect_provider)
            } else {
                strings.resolve(R.string.error_selected_provider_gone)
            }
            return null
        }
        session.loop.setStatus(RunStatus.Thinking("connecting"))
        effRefreshConnection(candidate.first.id)
        val retry = when {
            override != null -> runtime.registry.connectionFor(override)
            else -> effRegistryProvider()
        }
        val retryConn = retry?.first
        val retryStatus = retry?.second
        if (retryStatus is ConnectionStatus.Connected && retryConn != null) {
            val key = effApiKeyOf(retryConn.id)
            val resolved = effModel() ?: retryConn.modelId
            val base = retryConn.baseUrl
            if (key != null && resolved != null && base != null) {
                return ReadyBackend(
                    baseUrl = base,
                    key = key,
                    model = resolved,
                    kind = retryConn.kind,
                    contextTokens = retryStatus.models.firstOrNull { it.id == resolved }?.context,
                )
            }
            // Connected but the round still cannot run on it: a missing model is the
            // model-missing case (a pick fixes it); a missing key or URL is a dead
            // selection no connection transition can heal.
            session.loop.setStatus(RunStatus.Idle)
            lastResolveWasModelMissing = resolved == null && override == null
            session.loop.error.value = if (resolved == null) {
                strings.resolve(R.string.error_pick_model, retryConn.displayName)
            } else {
                strings.resolve(R.string.error_couldnt_connect, retryConn.displayName)
            }
            return null
        }
        session.loop.setStatus(RunStatus.Idle)
        lastResolveWasModelMissing = false
        session.loop.error.value = when {
            override != null ->
                strings.resolve(R.string.error_couldnt_connect, candidate.first.displayName)

            effModelRef() == null ->
                strings.resolve(R.string.error_couldnt_connect, candidate.first.displayName)

            else ->
                strings.resolve(R.string.error_selected_provider_down, candidate.first.displayName)
        }
        return null
    }
}
