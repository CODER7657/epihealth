package io.github.coder7657.epihealth

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val alerts by lazy { DangerAlerts(applicationContext) }
    private val phone by lazy { AndroidLocation(applicationContext) }
    private val model: AppModel by viewModels {
        viewModelFactory {
            initializer {
                AppModel(
                    Api(BuildConfig.API_URL),
                    AndroidLocation(applicationContext),
                    SystemClock::elapsedRealtime,
                )
            }
        }
    }

    private val today: TodayModel by viewModels {
        viewModelFactory {
            initializer {
                val app = applicationContext
                TodayModel(app) { Toast.makeText(app, R.string.no_voice, Toast.LENGTH_LONG).show() }
            }
        }
    }

    private var state by mutableStateOf<ScreenState?>(null)

    private val askLocation =
        registerForActivityResult(RequestMultiplePermissions()) { answers ->
            // After a "no", Android says if it would show its question again.
            model.onAnswered(
                isBlocked =
                    answers[ACCESS_FINE_LOCATION] != true &&
                        !shouldShowRequestPermissionRationale(
                            ACCESS_FINE_LOCATION,
                        ),
            )
        }

    private val takePhoto =
        registerForActivityResult(TakePicture()) { isTaken ->
            if (isTaken) readPhoto(today.camera.address()) else today.camera.delete()
        }

    private val choosePhoto = registerForActivityResult(PickVisualMedia()) { it?.let(::readPhoto) }

    private val actions =
        Actions(
            askLocation = { askLocation.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)) },
            openAppSettings = {
                open(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()),
                )
            },
            openLocationSettings = { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
            tryAgain = { model.tryAgain() },
            takePhoto = {
                try {
                    takePhoto.launch(today.camera.address())
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.no_camera, Toast.LENGTH_LONG).show()
                }
            },
            choosePhoto = { choosePhoto.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
            openLink = { open(Intent(Intent.ACTION_VIEW, it.toUri())) },
        )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) today.open() else today.restore(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    model.state.collect {
                        alerts.saw(model.lastPlace, phone.access())
                        state = it
                    }
                }
                model.watch()
            }
        }
        setContent {
            EpiHealthTheme { InTextDirection { state?.let { EpiHealthScreen(it, actions, today.tools) } } }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        today.save(outState)
    }

    override fun onStart() {
        super.onStart()
        alerts.resume()
        // Before anything is drawn, because the last state on the screen can be hours old.
        state = model.stateNow()
        if (today.tools.choices.showPicture) today.pictures.wake()
        today.tools.reader.onOpened()
        today.tools.sync?.opened()
    }

    override fun onStop() {
        super.onStop()
        today.tools.sync?.closed()
        today.tools.opening.close()
        // Who comes back wants to know about now.
        if (!isChangingConfigurations) {
            today.tools.dial.reset()
            today.tools.reader.onClosed()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) today.pictures.sleep() else today.pictures.shrink()
    }

    private fun readPhoto(address: Uri) {
        // Android may have ended the app behind the camera, and then it starts again on the first page.
        if (today.tools.page !in
            listOf(Page.LABEL, Page.COMPARE)
        ) {
            listOf(Page.DETAILS, Page.LABEL).forEach(today.tools::open)
        }
        today.readPhoto(address)
    }

    private fun open(intent: Intent) =
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.cant_open_link, Toast.LENGTH_LONG).show()
        }
}
