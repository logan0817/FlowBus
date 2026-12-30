package com.logan.flowbus.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.ToolProvider

class EventKeyJavaTypeSafetyTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `Java constructor accepts matching generic and runtime types`() {
        val (compiled, diagnostics) = compileConstructor("String")
        assertTrue(diagnostics, compiled)
    }

    @Test
    fun `Java constructor rejects conflicting generic and runtime types`() {
        val (compiled, diagnostics) = compileConstructor("Integer")
        assertFalse(diagnostics, compiled)
    }

    @Test
    fun `Java rejects publishing through read only sources and reading replay from live streams`() {
        val (compiled, diagnostics) = compile("""
            import com.logan.flowbus.core.*;
            public class JavaKeyCaller {
                void verify(EventSource<String> source, EventStream<String> stream) {
                    source.tryPublish("invalid");
                    stream.peekLatest();
                    stream.tryPublish(123);
                }
            }
        """.trimIndent())
        assertFalse(diagnostics, compiled)
        listOf("tryPublish", "peekLatest", "123").forEach { assertTrue(diagnostics, diagnostics.contains(it)) }
    }

    @Test
    fun `Java callers use stream without Kotlin indexing overloads`() {
        val (compiled, diagnostics) = compile("""
            import com.logan.flowbus.core.*;
            public class JavaKeyCaller {
                void verify(EventBus bus, FlowBus root, ScopedFlowBus shared, FlowBusScope owned) {
                    bus.get(Events.event("name", String.class));
                    root.get(Events.signal("root"));
                    shared.get(Events.replay("shared", Integer.class));
                    owned.get(Events.signal("owned"));
                }
            }
        """.trimIndent())
        assertFalse(diagnostics, compiled)
        for (receiver in listOf("bus", "root", "shared", "owned")) {
            assertTrue(diagnostics, diagnostics.contains("$receiver.get("))
        }
    }

    private fun compileConstructor(valueType: String) = compile("""
        import com.logan.flowbus.core.EventKey;
        import kotlin.jvm.JvmClassMappingKt;

        public class JavaKeyCaller {
            public EventKey<String> key() {
                return new EventKey<String>("java.type", JvmClassMappingKt.getKotlinClass($valueType.class));
            }
        }
    """.trimIndent())

    private fun compile(body: String): Pair<Boolean, String> {
        val compiler = checkNotNull(ToolProvider.getSystemJavaCompiler()) {
            "类型安全测试必须使用 JDK 运行。"
        }
        val source = temporaryFolder.newFile("JavaKeyCaller.java").apply { writeText(body) }
        // Gradle 的测试 worker 不保证 java.class.path 包含被测类，直接定位实际加载的产物。
        val classpath = listOf(EventKey::class.java, Unit::class.java, kotlinx.coroutines.Job::class.java)
            .map { File(it.protectionDomain.codeSource.location.toURI()).absolutePath }
            .distinct()
            .joinToString(File.pathSeparator)
        val diagnostics = DiagnosticCollector<JavaFileObject>()
        compiler.getStandardFileManager(diagnostics, null, Charsets.UTF_8).use { files ->
            val compiled = compiler.getTask(
                null,
                files,
                diagnostics,
                listOf(
                    "--release", "8", "-proc:none", "-Xlint:unchecked", "-Werror",
                    "-classpath", classpath, "-d", temporaryFolder.newFolder("classes").absolutePath
                ),
                null,
                files.getJavaFileObjects(source)
            ).call()
            return compiled to diagnostics.diagnostics.joinToString("\n")
        }
    }
}
