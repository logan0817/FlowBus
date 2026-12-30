package example.titles

import android.os.Bundle
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import com.logan.flowbus.eventBus

/** 三个接收者共用 Activity 来源。只有文档中的 Fragment 按钮发送事件。 */
class ExampleActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val panel = FrameLayout(this).apply { id = R.id.panel }
        val javaLabel = TextView(this).apply { text = "Java waiting" }
        val compose = ComposeView(this)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 200, 48, 0)
            addView(panel)
            addView(javaLabel)
            addView(compose)
        })
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().add(R.id.panel, TitleFragment()).commitNow()
        }
        TitleListener.bind(this, this, javaLabel)
        compose.setContent {
            var title by remember { mutableStateOf("waiting") }
            TitleEffect(eventBus) { title = it }
            AndroidView(factory = { TextView(it) }, update = { it.text = "Compose $title" })
        }
    }
}
