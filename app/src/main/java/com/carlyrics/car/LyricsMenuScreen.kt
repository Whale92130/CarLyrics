package com.carlyrics.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.model.Toggle
import com.carlyrics.AppReset
import com.carlyrics.LyricsResync

class LyricsMenuScreen(carContext: CarContext, private val preview: () -> Unit) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val previewRow = Row.Builder()
            .setTitle("Titanium • parked preview")
            .addText("Play the original track at 0:45. Tap lyrics to exit.")
            .setOnClickListener(ParkedOnlyOnClickListener.create {
                preview()
                finish()
            })
            .build()

        val lightModeRow = Row.Builder()
            .setTitle("Light mode")
            .addText("Use a light lyrics surface")
            .setToggle(
                Toggle.Builder { enabled ->
                    LyricsDisplaySettings.setLightMode(enabled)
                    invalidate()
                }
                    .setChecked(LyricsDisplaySettings.lightMode)
                    .build()
            )
            .build()

        val clusterInstructionsRow = Row.Builder()
            .setTitle("HUD nav")
            .addText("Show lyrics as fake navigation prompts")
            .setToggle(
                Toggle.Builder { enabled ->
                    LyricsDisplaySettings.setClusterInstructionsEnabled(enabled)
                    invalidate()
                }
                    .setChecked(LyricsDisplaySettings.clusterInstructionsEnabled)
                    .build()
            )
            .build()

        val mediaControlsRow = Row.Builder()
            .setTitle("Media controls")
            .addText(LyricsDisplaySettings.mediaControlsMenuText())
            .setToggle(
                Toggle.Builder { enabled ->
                    LyricsDisplaySettings.setMediaControlsEnabled(enabled)
                    invalidate()
                }
                    .setChecked(LyricsDisplaySettings.mediaControlsEnabled)
                    .build()
            )
            .build()

        val scrollAffordanceRow = Row.Builder()
            .setTitle(INVISIBLE_ROW_TITLE)
            .build()

        val recenterLyricsRow = Row.Builder()
            .setTitle("Recenter / Resync Lyrics")
            .addText("Restore layout and resync timing")
            .setOnClickListener {
                LyricsDisplaySettings.reset()
                LyricsResync.request()
                invalidate()
                finish()
            }
            .build()

        val fixLyricsRow = Row.Builder()
            .setTitle("Fix Lyrics")
            .addText("Fetch lyrics again")
            .setOnClickListener {
                AppReset.request()
                invalidate()
                finish()
            }
            .build()

        @Suppress("DEPRECATION")
        return ListTemplate.Builder()
            .setTitle("Menu")
            .setHeaderAction(Action.BACK)
            .setSingleList(
                ItemList.Builder()
                    .addItem(previewRow)
                    .addItem(recenterLyricsRow)
                    .addItem(fixLyricsRow)
                    .addItem(clusterInstructionsRow)
                    .addItem(lightModeRow)
                    .addItem(mediaControlsRow)
                    .addItem(scrollAffordanceRow)
                    .build()
            )
            .build()
    }

    companion object {
        private const val INVISIBLE_ROW_TITLE = "\u200B"
    }
}
