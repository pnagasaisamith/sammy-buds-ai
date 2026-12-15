package ai.sammybuds.app

import ai.sammybuds.protocol.NoiseMode
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Quick Settings tile: toggles Noise cancelling <-> Transparency on the earbuds, with read-back. */
class NoiseTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() = render()

    override fun onClick() {
        val cur = engine.state.value.noise?.value
        val next = if (cur == NoiseMode.ANC.wire) NoiseMode.TRANSPARENCY else NoiseMode.ANC
        if (android.os.Build.VERSION.SDK_INT >= 29) qsTile?.apply { subtitle = "Switching…"; updateTile() }
        scope.launch { engine.setNoise(next); render() }
    }

    private fun render() {
        val t = qsTile ?: return
        val s = engine.state.value
        val mode = s.noise?.value?.let { NoiseMode.of(it) }
        t.state = when { s.link != Link.CONNECTED -> Tile.STATE_UNAVAILABLE; mode == NoiseMode.ANC -> Tile.STATE_ACTIVE; else -> Tile.STATE_INACTIVE }
        t.label = "Noise control"
        if (android.os.Build.VERSION.SDK_INT >= 29) t.subtitle = if (s.link != Link.CONNECTED) "Open app to connect" else mode?.label ?: "–"
        t.updateTile()
    }
}
