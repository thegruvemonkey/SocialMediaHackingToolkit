package com.threadmind.app.keyboard

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.threadmind.app.App
import com.threadmind.app.ui.ThreadMindTheme

/** A see-through window that closes itself as soon as the keyboard's AI request is done. */
class AiWindowActivity : ComponentActivity() {
    private val keyboard get() = (application as App).keyboard

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Leaves the keyboard and the text field underneath as they were.
        window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        setContent {
            ThreadMindTheme {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp, shadowElevation = 6.dp) {
                        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(24.dp))
                            Text("Thinking on this phone…", Modifier.padding(start = 16.dp))
                        }
                    }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); keyboard.window = this }

    override fun onPause() {
        super.onPause()
        if (keyboard.window === this) keyboard.window = null
        if (!isFinishing) finish()
    }
}
