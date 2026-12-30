import com.logan.flowbus.core.FlowBusScope
import com.logan.flowbus.core.event
import com.logan.flowbus.core.replayEvent

class Login(scope: FlowBusScope) {
    private val login = scope[event<String>("auth.login")]
    private val sync = scope[replayEvent<Int>("sync.progress", replay = 1)]

    fun notifications(ready: () -> Unit) = login.asSource().flow(ready)
    suspend fun notifyUser(id: String) = login.emit(id)
    fun history() = sync.asSource().flow()
    suspend fun progress(value: Int) = sync.emit(value)
    fun consume() = sync.consumeLatest()
}
