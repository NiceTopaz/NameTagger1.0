package com.nametaghelper

import android.graphics.RectF

/**
 * Keeps boxes steady between frames: matches new detections to existing boxes,
 * smooths their movement and keeps a box alive for a couple of frames if the tag is briefly missed.
 */
class BoxTracker {
    private class Track(val box: RectF, var misses: Int)

    private val tracks = ArrayList<Track>()

    fun update(dets: List<RectF>): List<RectF> {
        val used = BooleanArray(dets.size)
        for (t in tracks) {
            var best = -1
            var bestIou = 0.25f
            for (i in dets.indices) {
                if (used[i]) continue
                val v = iou(t.box, dets[i])
                if (v > bestIou) { bestIou = v; best = i }
            }
            if (best >= 0) {
                used[best] = true
                val d = dets[best]
                val k = 0.65f
                t.box.set(
                    t.box.left + (d.left - t.box.left) * k,
                    t.box.top + (d.top - t.box.top) * k,
                    t.box.right + (d.right - t.box.right) * k,
                    t.box.bottom + (d.bottom - t.box.bottom) * k
                )
                t.misses = 0
            } else {
                t.misses++
            }
        }
        tracks.removeAll { it.misses > Cfg.PERSIST_FRAMES }
        for (i in dets.indices) if (!used[i]) tracks.add(Track(RectF(dets[i]), 0))
        return tracks.map { RectF(it.box) }
    }

    fun clear() = tracks.clear()
}
