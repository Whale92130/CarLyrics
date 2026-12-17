package com.carlyrics.car

import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.carlyrics.R

/**
 * Car-side screen for the map surface. The template intentionally has no pane or
 * navigation info so lyrics are rendered only by [LyricsSurfaceCallback].
 */
class LyricsScreen(carContext: CarContext, worker: android.os.Handler = CarRenderThread.handler) : Screen(carContext) {

    private val surfaceCallback = LyricsSurfaceCallback(carContext, worker)

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                surfaceCallback.close()
            }

            override fun onStart(owner: LifecycleOwner) {
                registerSurfaceCallback()
            }
        })
    }

    override fun onGetTemplate(): Template {
        registerSurfaceCallback()
        return NavigationTemplate.Builder()
            .setActionStrip(
                ActionStrip.Builder()
                    .addAction(
                        Action.Builder()
                            .setIcon(
                                CarIcon.Builder(
                                    IconCompat.createWithResource(
                                        carContext,
                                        R.drawable.ic_more_vert
                                    )
                                ).build()
                            )
                            .setOnClickListener {
                                carContext.getCarService(ScreenManager::class.java)
                                    .push(LyricsMenuScreen(carContext))
                            }
                            .build()
                    )
                    .build()
            )
            .build()
    }

    private fun registerSurfaceCallback() {
        carContext.getCarService(AppManager::class.java)
            .setSurfaceCallback(surfaceCallback)
    }
}
