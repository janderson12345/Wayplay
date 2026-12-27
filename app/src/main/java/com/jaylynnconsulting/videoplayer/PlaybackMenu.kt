package com.jaylynnconsulting.videoplayer

import androidx.annotation.OptIn
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.DefaultTrackNameProvider

/** Host-rendered controls also work with the car's rotary input. */
@OptIn(UnstableApi::class)
class PlaybackMenu(context: CarContext, private var type: Int?, private val current: () -> Player?) : Screen(context) {
    private val names = DefaultTrackNameProvider(context.resources)

    override fun onGetTemplate(): ListTemplate {
        val player = current()
        val list = ItemList.Builder()
        val category = type
        val title = when (category) {
            C.TRACK_TYPE_TEXT -> R.string.car_subtitles
            C.TRACK_TYPE_AUDIO -> R.string.car_audio
            else -> R.string.car_controls
        }
        fun option(label: String, selected: Boolean = false, click: (Player) -> Unit) {
            list.addItem(Row.Builder().setTitle(label)
                .apply { if (selected) addText(carContext.getString(R.string.car_selected)) }
                .setOnClickListener {
                    val active = current()
                    if (active != null && active === player) click(active)
                }.build())
        }
        if (player == null) {
            list.addItem(Row.Builder().setTitle(carContext.getString(R.string.nothing_here)).build())
        } else if (category == null) {
            val pause = player.playWhenReady
            option(carContext.getString(if (pause) R.string.car_pause else R.string.car_play)) {
                if (pause) it.pause() else it.play()
                finish()
            }
            if (player.isCurrentMediaItemSeekable) {
                option(carContext.getString(R.string.car_rewind, MovieOverlay.BACK_SECONDS)) {
                    it.skipSeconds(-MovieOverlay.BACK_SECONDS)
                    finish()
                }
                option(carContext.getString(R.string.car_forward, MovieOverlay.FORWARD_SECONDS)) {
                    it.skipSeconds(MovieOverlay.FORWARD_SECONDS)
                    finish()
                }
            }
            option(carContext.getString(R.string.car_audio)) { type = C.TRACK_TYPE_AUDIO; invalidate() }
            option(carContext.getString(R.string.car_subtitles)) { type = C.TRACK_TYPE_TEXT; invalidate() }
        } else {
            val groups = player.currentTracks.groups.filter { it.type == category }
            val subtitles = category == C.TRACK_TYPE_TEXT
            option(carContext.getString(if (subtitles) R.string.car_off else R.string.car_auto),
                if (subtitles) groups.none { it.isSelected }
                else player.trackSelectionParameters.overrides.values.none { it.type == category }) {
                it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(category).setTrackTypeDisabled(category, subtitles).build()
                finish()
            }
            var count = 0
            for (group in groups) {
                for (index in 0 until group.length) {
                    if (!group.isTrackSupported(index)) continue
                    count++
                    val format = group.getTrackFormat(index)
                    val label = listOfNotNull(format.label, names.getTrackName(format))
                        .filter { it.isNotBlank() }.distinct().joinToString(" · ")
                    option(label.ifBlank { carContext.getString(R.string.car_track, count) },
                        group.isTrackSelected(index)) { select(it, group, index) }
                }
            }
            if (count == 0) list.addItem(Row.Builder().setTitle(carContext.getString(R.string.car_no_tracks)).build())
        }
        return ListTemplate.Builder().setHeader(Header.Builder().setTitle(carContext.getString(title))
            .setStartHeaderAction(Action.BACK).build()).setSingleList(list.build()).build()
    }

    private fun select(player: Player, group: Tracks.Group, index: Int) {
        if (player.currentTracks.groups.none { it.mediaTrackGroup == group.mediaTrackGroup }) {
            invalidate()
            return
        }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(group.type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
        finish()
    }
}
