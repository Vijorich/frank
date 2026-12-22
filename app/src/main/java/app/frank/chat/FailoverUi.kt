package app.frank.chat

/** A labeled one-shot action the error row renders ("Continue on <provider>"). */
internal data class LabeledAction(val label: String, val action: () -> Unit)
