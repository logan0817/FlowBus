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

    private fun compileConstructor(valueType: String): Pair<Boolean, String> {
        val compiler = checkNotNull(ToolProvider.getSystemJavaCompiler()) {
            "类型安全测试必须使用 JDK 运行。"
        }
        val source = temporaryFolder.newFile("JavaKeyCaller.java").apply {
            writeText(
                """
                import com.logan.flowbus.core.EventKey;
                import kotlin.jvm.JvmClassMappingKt;

                public class JavaKeyCaller {
                    public EventKey<String> key() {
                        return new EventKey<String>("java.type",
                            JvmClassMappingKt.getKotlinClass($valueType.class));
                    }
                }
                """.trimIndent()
            )
        }
        // Gradle 的测试 worker 不保证 java.class.path 包含被测类，直接定位实际加载的产物。
        val classpath = listOf(EventKey::class.java, Unit::class.java)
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
