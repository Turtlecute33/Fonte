package app.fonte.ui.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.fonte.transfer.AddLink

/** The back stack. A ViewModel, so it survives configuration changes. Every route is in it at most once. */
class Navigator : ViewModel() {
    private val stack = mutableStateListOf<Route>(Route.Home)

    val backStack: List<Route> get() = stack

    /** A link that another app shared or opened; the home screen opens the add sheet with it. */
    var request by mutableStateOf<AddLink.Request?>(null)

    /** Opens [route]. When it is in the stack already, goes back to it instead. */
    fun go(route: Route) {
        val index = stack.indexOf(route)
        if (index < 0) stack += route else stack.removeRange(index + 1, stack.size)
    }

    /** Does nothing on the last route: a second fast tap on a Back arrow must not close the app. System back leaves it. */
    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun home() = stack.removeRange(1, stack.size)
}
