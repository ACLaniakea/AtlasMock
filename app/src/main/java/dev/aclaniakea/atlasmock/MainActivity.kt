package dev.aclaniakea.atlasmock

import android.Manifest
import android.content.Intent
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
        handlePickIntent(intent)
        setContent { AtlasApp(viewModel) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePickIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshEnvironment()
    }

    private fun handlePickIntent(intent: Intent?) {
        val pkg = intent?.getStringExtra(EXTRA_PICK_FOR_PACKAGE)?.trim().orEmpty()
        if (pkg.isNotEmpty()) {
            viewModel.startPickingLocationForApp(pkg)
            intent?.removeExtra(EXTRA_PICK_FOR_PACKAGE)
        }
    }

    companion object {
        const val EXTRA_PICK_FOR_PACKAGE = "dev.aclaniakea.atlasmock.EXTRA_PICK_FOR_PACKAGE"
    }
}
