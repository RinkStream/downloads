package com.rinkstream.pricehawk

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlinx.coroutines.flow.MutableStateFlow
import com.rinkstream.pricehawk.ui.PriceHawkRoot
import com.rinkstream.pricehawk.work.Notifier

/** Something to open when the activity starts: a notification's item or a shared product link. */
sealed interface LaunchRequest {
    data class OpenItem(val id: String) : LaunchRequest
    data class SharedUrl(val url: String) : LaunchRequest
}

class MainActivity : ComponentActivity() {
    private val launch = MutableStateFlow<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent { PriceHawkRoot(launch) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(Notifier.EXTRA_ITEM_ID)?.let { launch.value = LaunchRequest.OpenItem(it); return }
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            Regex("""https?://\S+""").find(text)?.value?.let { launch.value = LaunchRequest.SharedUrl(it) }
        }
    }
}
