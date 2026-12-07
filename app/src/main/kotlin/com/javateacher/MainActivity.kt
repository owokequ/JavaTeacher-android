package com.javateacher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.javateacher.reminder.OPEN_REVIEWS
import com.javateacher.reminder.REVIEW_LAUNCHER
import com.javateacher.ui.TeacherApp
import com.javateacher.ui.TeacherTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val reviewLaunches = MutableStateFlow(0)
    private lateinit var model: TeacherViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = ViewModelProvider(this)[TeacherViewModel::class.java]
        if (savedInstanceState == null) handleLaunch(intent)
        setContent { TeacherTheme { TeacherApp(model, reviewLaunches) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunch(intent)
    }

    override fun onStop() {
        model.flushDraftOnStop()
        super.onStop()
    }

    private fun handleLaunch(intent: Intent?) {
        // A launcher Intent cannot impersonate the notification's private alias; ignore all extras.
        if (intent?.action == OPEN_REVIEWS && intent.component?.className == REVIEW_LAUNCHER) {
            reviewLaunches.value += 1
        }
    }
}
