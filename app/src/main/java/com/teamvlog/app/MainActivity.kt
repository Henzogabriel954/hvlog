package com.teamvlog.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.teamvlog.app.core.contract.TeamVlogActions
import com.teamvlog.app.ui.navigation.TeamVlogNavHost
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var openQuickRecord by mutableStateOf(false)
    private var quickRecordNonce by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        handleIncomingIntent(intent)

        val deps = (application as TeamVlogApp).dependencies
        setContent {
            LaunchedEffect(quickRecordNonce) {
                if (quickRecordNonce > 0) {
                    openQuickRecord = true
                    delay(150)
                    openQuickRecord = false
                }
            }
            TeamVlogNavHost(
                dependencies = deps,
                openQuickRecord = openQuickRecord,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == TeamVlogActions.ACTION_QUICK_RECORD) {
            quickRecordNonce += 1
        }
    }
}
