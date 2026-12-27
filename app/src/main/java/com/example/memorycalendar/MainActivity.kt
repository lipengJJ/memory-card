package com.example.memorycalendar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

class MainActivity : ComponentActivity() {
    private var revision by mutableStateOf(0)
    private val libraryHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val libraryChanged = Runnable { revision++ }
    private val libraryObserver = object : android.database.ContentObserver(libraryHandler) {
        override fun onChange(selfChange: Boolean) {
            libraryHandler.removeCallbacks(libraryChanged)
            libraryHandler.postDelayed(libraryChanged, 1000)
        }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, libraryObserver)
        contentResolver.registerContentObserver(android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY), true, libraryObserver)
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(libraryObserver)
        libraryHandler.removeCallbacks(libraryChanged)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        revision++
        scheduleWidgetRotation(applicationContext)
        refreshWidget(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(transparent),
            navigationBarStyle = SystemBarStyle.dark(transparent),
        )
        val store = MemoryStore(applicationContext)
        val artwork = ArtworkLoader(applicationContext)
        // Initialize AlbumSession's Compose state before the composition snapshot opens.
        AlbumSession.current

        setContent {
            val settings by store.settings.collectAsState(initial = null)

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFF5DCA8),
                    onPrimary = Color(0xFF29251D),
                    background = Color(0xFF242620),
                    surface = Color(0xFF2D3025),
                    onSurface = Color(0xFFFFF7E7),
                ),
            ) {
                val current = settings
                when {
                    current?.readFailed == true -> ErrorScreen("读取回忆设置失败，请关闭应用后重试。")
                    current != null -> MemoryHome(
                        settings = current,
                        revision = revision,
                        store = store,
                        artwork = artwork,
                    )
                    else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
        }
    }
}
