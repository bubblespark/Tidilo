package me.bubblespark.tidilo

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.ImportRepository
import me.bubblespark.tidilo.data.InvalidImportUrlException
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator
import me.bubblespark.tidilo.ui.screens.share.SavedCard
import me.bubblespark.tidilo.ui.screens.share.ShareCardTravel
import me.bubblespark.tidilo.ui.screens.share.ShareResult
import me.bubblespark.tidilo.ui.screens.share.ShareSaveViewModel
import me.bubblespark.tidilo.ui.screens.share.ShareState
import me.bubblespark.tidilo.ui.theme.TidiloTheme

/**
 * Saves a page shared from another app. A small window at the bottom shows the save and its result over that app.
 * While it is open no touch reaches the app behind, so the first touch anywhere closes it.
 */
class ShareReceiverActivity : ComponentActivity() {
    private val model: ShareSaveViewModel by viewModels {
        val app = applicationContext as TidiloApplication
        viewModelFactory {
            initializer {
                ShareSaveViewModel(app.applicationScope, { ImportRepository.getInstance(app).importManually(it) },
                    onUnseen = { showToast(app, it) })
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        disableActivityTransitions()
        super.onCreate(savedInstanceState)
        val isNew = savedInstanceState == null
        if (isNew && !AppConfig.shareAnimationEnabled.value) {
            saveInBackground()
            finish()
            return
        }
        if (isNew) model.start(sharedUrl())
        // The process died while saving: what became of the page is unknown, and saving again is the user's decision.
        if (!model.started) {
            finish()
            return
        }
        lifecycleScope.launch {
            model.state.first { it == ShareState.Closed }
            finish()
        }
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val theme by AppConfig.currentTheme.collectAsStateWithLifecycle()
            TidiloTheme(theme = theme, blurEnabled = false) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = ShareCardTravel), Alignment.Center) {
                    SavedCard((state as? ShareState.Done)?.result, animate = isNew, onShown = model::onShown, onDone = model::close)
                }
            }
        }
        placeWindow()
    }

    // Android stops and destroys the Activity some time after its window is gone, so leaving closes the model itself:
    // Back in finish, Home and another Activity in onPause. A rotation keeps it open.
    override fun onPause() {
        if (!isChangingConfigurations) model.close()
        super.onPause()
    }

    override fun finish() {
        model.close()
        super.finish()
        disableActivityTransitions()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE || event.actionMasked == MotionEvent.ACTION_DOWN) {
            model.close()
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    /**
     * As high as its content and above the navigation bar, so the bars and the keyboard of the app behind stay as they
     * are. To be called after `setContent`, which gives a floating window its default size.
     */
    private fun placeWindow() = with(window) {
        setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        setGravity(Gravity.BOTTOM)
        addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
    }

    private fun disableActivityTransitions() {
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
    }

    private fun isTextShare() = intent?.action == Intent.ACTION_SEND && intent.type == "text/plain"

    private fun sharedUrl(): String? =
        if (isTextShare()) ImportRepository.extractUrlFromText(intent.getStringExtra(Intent.EXTRA_TEXT)) else null

    /** With the sharing animation off, notifications are the only sign of a share that saved nothing. */
    private fun saveInBackground() {
        val url = sharedUrl()
        if (url != null) ImportRepository.getInstance(applicationContext).importUrl(url)
        else NotificationCoordinator.getInstance(applicationContext).importError(InvalidImportUrlException())
    }
}

private fun showToast(app: TidiloApplication, result: ShareResult) = ContextCompat.getMainExecutor(app).execute {
    Toast.makeText(app, app.getString(result.text), Toast.LENGTH_SHORT).show()
}
