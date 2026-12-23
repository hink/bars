package xyz.hink.bars

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import xyz.hink.bars.ui.BarsTheme
import xyz.hink.bars.ui.Home
import xyz.hink.bars.ui.Onboarding

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BarsTheme {
                val state by BarsApp.app.state.collectAsStateWithLifecycle()
                if (state.cfg.optBoolean("onboarded")) {
                    Home()
                } else {
                    Onboarding(onDone = { BarsApp.app.updateConfig { it.put("onboarded", true) } })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Setup.refresh(this)
        BarsApp.app.refreshModels()
    }
}
