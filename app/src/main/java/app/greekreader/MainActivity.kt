package app.greekreader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.greekreader.ui.AppNav
import app.greekreader.ui.GreekReaderTheme
import app.greekreader.ui.SetupScreen

class MainActivity : ComponentActivity() {
    private val vm: LibraryViewModel by viewModels()

    /** The greekreader:// link already handled, kept across recreation so it isn't opened twice. */
    private var handledLink: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A link can also arrive while Android restores the activity (savedInstanceState set),
        // so compare with the link last handled instead of skipping every restore.
        handledLink = savedInstanceState?.getString("handledLink")
        takeLink(intent)
        setContent {
            GreekReaderTheme {
                Surface(Modifier.fillMaxSize()) {
                    when (val s = vm.state) {
                        LibraryState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        is LibraryState.Missing -> SetupScreen(vm, s.error)
                        // A new generation (library updated) restarts navigation,
                        // since row ids in the old back stack are no longer valid.
                        is LibraryState.Ready -> key(s.generation) { AppNav(s.library, vm) }
                    }
                }
            }
        }
    }

    // singleTask: a link from another app while we're running comes here
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handledLink = null
        takeLink(intent)
    }

    private fun takeLink(intent: Intent?) {
        val link = intent?.data?.toString() ?: return
        if (link == handledLink) return
        handledLink = link
        vm.openLink(intent.data)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("handledLink", handledLink)
    }
}
