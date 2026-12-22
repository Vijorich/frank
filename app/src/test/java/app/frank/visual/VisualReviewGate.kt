package app.frank.visual

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.Description
import org.junit.runner.Runner
import org.junit.runner.manipulation.Filter
import org.junit.runner.manipulation.Filterable
import org.junit.runner.manipulation.Sortable
import org.junit.runner.manipulation.Sorter
import org.junit.runner.notification.RunNotifier

/**
 * JUnit entry point for the `*VisualReview` capture classes: with VISUAL_REVIEW
 * unset it fires zero test events, so the capture methods never show up as green
 * in CI. With the variable set it delegates to the normal AndroidJUnit4/Robolectric
 * runner.
 *
 * Run the whole pack with:
 * ```
 * VISUAL_REVIEW=1 ./gradlew testDebugUnitTest --tests "app.frank.visual.*"
 * ```
 */
class VisualReviewGate(klass: Class<*>) : Runner(), Filterable, Sortable {

    private val delegate by lazy { AndroidJUnit4(klass) }

    override fun getDescription(): Description = delegate.description

    override fun run(notifier: RunNotifier) {
        if (System.getenv("VISUAL_REVIEW") != null) delegate.run(notifier)
    }

    override fun filter(filter: Filter) = delegate.filter(filter)

    override fun sort(sorter: Sorter) = delegate.sort(sorter)
}
