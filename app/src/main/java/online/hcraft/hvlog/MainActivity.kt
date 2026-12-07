package online.hcraft.hvlog

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import online.hcraft.hvlog.core.contract.TeamVlogActions
import online.hcraft.hvlog.ui.navigation.TeamVlogNavHost

class MainActivity : ComponentActivity() {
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
            TeamVlogNavHost(
                dependencies = deps,
                quickRecordNonce = quickRecordNonce,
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
            intent.action = null
        }
    }
}
