@file:OptIn(ExperimentalNucleusApi::class)

package io.github.kdroidfilter.seforimapp.framework.desktop

import androidx.compose.ui.unit.dp
import dev.nucleusframework.window.ExperimentalNucleusApi
import dev.nucleusframework.window.tao.DockSide
import dev.nucleusframework.window.tao.SatelliteLayoutSnapshot
import dev.nucleusframework.window.tao.SatellitePlacement
import dev.nucleusframework.window.tao.SatelliteSnapshot
import dev.nucleusframework.window.tao.SatelliteWorkspace
import io.github.kdroidfilter.seforimapp.framework.session.SavedDock
import io.github.kdroidfilter.seforimapp.framework.session.SavedPane

/**
 * The dock for the session file. [idPrefix] is what the window adds to its panes' ids: windows get
 * new ids at every launch. A floating pane is left out, so it comes back docked at its home; which
 * panes are open is each tab's own state (see `PaneSync`).
 */
internal fun SatelliteWorkspace.toSavedDock(idPrefix: String): SavedDock {
    val layout = snapshot()
    val panes = HashMap<String, SavedPane>()
    for ((id, satellite) in layout.satellites) {
        val docked = satellite.placement as? SatellitePlacement.Docked ?: continue
        panes[id.removePrefix(idPrefix)] = SavedPane(docked.side.name, docked.order, docked.extent?.value, docked.weight)
    }
    return SavedDock(panes, layout.dockExtents.entries.associate { (side, extent) -> side.name to extent.value })
}

/** Puts the panes of [saved] back where they were; what this version cannot read keeps its default place. */
internal fun SatelliteWorkspace.restoreDock(
    saved: SavedDock,
    idPrefix: String,
) {
    val satellites = HashMap<String, SatelliteSnapshot>()
    for ((id, pane) in saved.panes) {
        val side = dockSideOf(pane.side) ?: continue
        if (pane.weight <= 0f) continue
        val placement = SatellitePlacement.Docked(side, pane.order, pane.extent?.dp, pane.weight)
        satellites[idPrefix + id] = SatelliteSnapshot(placement, isOpen = false)
    }
    val extents = saved.sideExtents.entries.mapNotNull { (name, extent) -> dockSideOf(name)?.let { it to extent.dp } }
    restore(SatelliteLayoutSnapshot(satellites, extents.toMap()))
}

private fun dockSideOf(name: String): DockSide? = DockSide.entries.firstOrNull { it.name == name }
