package ch.lkmc.bangnidraw.data

import ch.lkmc.bangnidraw.engine.core.LayerId
import ch.lkmc.bangnidraw.engine.core.Monitor
import ch.lkmc.bangnidraw.engine.core.TileKey
import ch.lkmc.bangnidraw.engine.core.synchronized

/** Thread-safe before-image capture for one direct-to-layer stroke. */
class RmwHistoryCapture {

    data class Snapshot(
        val layer: LayerId,
        val keys: List<TileKey>,
        val mirrorBefore: Map<Pair<LayerId, TileKey>, ByteArray>,
    )

    private data class Open(
        val layer: LayerId,
        val keys: LinkedHashSet<TileKey> = LinkedHashSet(),
        val mirrorBefore: LinkedHashMap<Pair<LayerId, TileKey>, ByteArray> = LinkedHashMap(),
    )

    private var open: Open? = null

    private val lock = Monitor()

    fun begin(layer: LayerId) {
        synchronized(lock) {
            open = Open(layer)
        }
    }

    fun touch(
        layer: LayerId,
        keys: List<Pair<LayerId, TileKey>>,
        mirrorBefore: Map<Pair<LayerId, TileKey>, ByteArray>,
    ): Boolean {
        synchronized(lock) {
            val current = open ?: return false
            if (current.layer != layer || keys.any { it.first != layer }) return false

            for (key in keys) {
                if (!current.keys.add(key.second)) continue
                mirrorBefore[key]?.let { current.mirrorBefore[key] = it.copyOf() }
            }
            return true
        }
    }

    fun finish(layer: LayerId): Snapshot? {
        synchronized(lock) {
            val current = open ?: return null
            if (current.layer != layer) return null
            open = null
            return Snapshot(
                current.layer,
                current.keys.toList(),
                current.mirrorBefore.toMap(),
            )
        }
    }

    /** Drops GPU-only before-images when their GL context no longer exists. */
    fun reset() {
        synchronized(lock) {
            open = null
        }
    }
}
