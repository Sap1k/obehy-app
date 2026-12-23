package cz.obehy.feature.map

import cz.obehy.core.map.MapStart
import cz.obehy.core.model.LatLon
import javax.inject.Inject
import javax.inject.Singleton

/** Where the map opens: around the user, or on all of Czechia when it's not known where they are. */
@Singleton
internal class MapStarts
    @Inject
    constructor() {
        private var last: MapStart? = null

        /** For a user last seen at [me]. While they stay around, it's the same place: a map drawn ahead still fits. */
        fun around(me: LatLon?): MapStart {
            val start = if (me == null) CZECHIA else MapStart(me, ZOOM_HERE)
            return last?.takeIf { it.zoom == start.zoom && it.at.metresTo(start.at) < SAME_PLACE_M }
                ?: start.also { last = it }
        }

        companion object {
            val CZECHIA = MapStart(LatLon(49.8, 15.5), 7.0)
            private const val ZOOM_HERE = 13.0
            private const val SAME_PLACE_M = 200.0
        }
    }
