package dev.aclaniakea.atlasmock

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import dev.aclaniakea.atlasmock.ui.AtlasApp
import org.osmdroid.config.Configuration

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<AtlasViewModel>()
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Configuration.getInstance().userAgentValue = packageName
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { AtlasApp(viewModel) }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshEnvironment()
    }
}
