import com.logan.flowbus.core.FlowBus
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** 三次运行共用相同业务断言，调用层分别在对应版本下编译。 */
fun main(args: Array<String>) = runBlocking {
    val (stage, expectedJar) = args
    val loaded = File(FlowBus::class.java.protectionDomain.codeSource.location.toURI()).canonicalFile
    check(loaded == File(expectedJar)) { "Unexpected Core JAR for $stage" }
    withTimeout(5_000) {
        val bus = FlowBus()
        val owner = Job()
        val session = bus.openScope("account", owner)
        val login = Login(session)
        check(login.consume() == null)
        login.notifyUser("offline")
        val ready = CompletableDeferred<Unit>()
        // 用同一条流中的后续事件划定观察范围，避免 first() 提前退出而漏掉重复广播。
        val delivered = async {
            login.notifications { ready.complete(Unit) }.takeWhile { it != "signed-out" }.toList()
        }
        ready.await()
        login.notifyUser("signed-in")
        login.notifyUser("signed-out")
        check(delivered.await() == listOf("signed-in")) { "$stage: unexpected login notifications" }

        login.progress(30)
        login.progress(100)
        val replayed = CompletableDeferred<Unit>()
        val updated = CompletableDeferred<Unit>()
        val progress = async {
            login.history().onEach {
                if (it == 100) replayed.complete(Unit)
                if (it == 50) updated.complete(Unit)
            }.takeWhile { it != 75 }.toList()
        }
        replayed.await()
        check(login.consume() == 100 && login.consume() == null)
        login.progress(50)
        // 默认回放容量只有 1，收到实时值后才能发送下一条，避免触发 DROP_OLDEST。
        updated.await()
        login.progress(75)
        check(progress.await() == listOf(100, 50)) { "$stage: unexpected replay or live progress" }
        owner.complete()
        check(session.isClosed)
        val replacement = bus.openScope("account")
        try {
            check(Login(replacement).consume() == null)
        } finally {
            replacement.close()
        }
    }
    println("PASS session $stage " + loaded.name)
}
