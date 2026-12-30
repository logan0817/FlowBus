import com.logan.flowbus.core.FlowBusScope
import com.logan.flowbus.core.eventKey

class Login(private val scope: FlowBusScope) {
    private val login = eventKey<String>("auth.login")
    private val sync = eventKey<Int>("sync.progress")

    fun notifications(ready: () -> Unit) = scope.flow(login, ready)
    suspend fun notifyUser(id: String) = scope.emit(login, id)
    fun history() = scope.stickyFlow(sync)
    suspend fun progress(value: Int) = scope.emitSticky(sync, value)
    fun consume() = scope.consumeStickyLatest(sync)
}
