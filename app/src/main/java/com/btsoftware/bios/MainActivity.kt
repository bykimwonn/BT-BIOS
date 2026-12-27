package com.btsoftware.bios

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.btsoftware.bios.ui.BtBiosApp

class MainActivity : ComponentActivity() {
    private val viewModel: BtBiosViewModel by viewModels()

    private val addNetworkLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        viewModel.onAddNetworkResult(result.resultCode, result.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val colors = darkColorScheme(
                primary = Color(0xFF4DD0E1),
                background = Color.Black,
                surface = Color(0xFF121212),
            )
            MaterialTheme(colorScheme = colors) {
                Surface(modifier = Modifier, color = MaterialTheme.colorScheme.background) {
                    BtBiosApp(viewModel, ::launchAddNetwork)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }

    private fun launchAddNetwork(ssid: String, passphrase: String) {
        val intent = viewModel.buildAddNetworkIntent(ssid, passphrase)
        if (intent == null) {
            viewModel.message.value = "Android 11+ is required for user-approved saved-network addition"
            return
        }
        addNetworkLauncher.launch(intent)
    }
}
