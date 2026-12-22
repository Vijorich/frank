package app.frank

fun interface StringsResolver {
    fun resolve(resId: Int, vararg args: Any): String

    companion object {
        /** Test-only double: resolves every id to its numeric value, so a bare JVM
         *  harness needs no Android resources. It must never reach a user-facing
         *  surface — [app.frank.chatvm.ChatRuntime] deliberately has no default for
         *  its resolver, so Metro has to inject the real one
         *  ([app.frank.di.AppGraph.strings]) and an error bubble can never render a
         *  numeric resource id. */
        val placeholder: StringsResolver = StringsResolver { resId, _ -> resId.toString() }
    }
}
