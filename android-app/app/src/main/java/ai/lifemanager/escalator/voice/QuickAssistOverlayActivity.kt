package ai.lifemanager.escalator.voice

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import ai.lifemanager.escalator.MainActivity
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ai.lifemanager.escalator.R

/** Minimal ASSIST/settings entry point; permission onboarding is implemented separately. */
class QuickAssistOverlayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Surface(Modifier.padding(24.dp), shape = MaterialTheme.shapes.large) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(R.string.assist_setup_message))
                            Button(onClick = ::openAssistantSettings) {
                                Text(stringResource(R.string.assist_open_settings))
                            }
                            TextButton(onClick = { finish() }) {
                                Text(stringResource(R.string.assist_close))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun openAssistantSettings() {
        try {
            startActivity(Intent(this, MainActivity::class.java))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.assist_settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }
}
