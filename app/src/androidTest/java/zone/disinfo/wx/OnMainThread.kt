package zone.disinfo.wx

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher

/**
 * For the rules of tests that open the whole app: what a page does goes on on the main thread, as on a phone.
 *
 * By default these tools let it go on on whichever thread it waited for, so one that read a file could lay out the page
 * while the main thread drew it: "performMeasureAndLayout called during measure layout", now and then.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun onMainThread(): CoroutineContext = StandardTestDispatcher()
