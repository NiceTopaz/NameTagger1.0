package com.nametaghelper

/** Tuning constants. Change these if there are too many / too few boxes. */
object Cfg {
    /** Minimum confidence for a normal part of the screen. */
    const val BASE_CONF = 0.45f

    /** Stricter confidence inside the game's own HUD areas (hotbar, health bars, FPS text, D-pad). */
    const val HUD_CONF = 0.70f

    /** Long side (pixels) of the captured screen image. Smaller = faster, but far tags get harder to see. */
    const val CAPTURE_LONG_SIDE = 1280

    /** Boxes stay on screen for this many frames after a tag was last seen (stops flicker). */
    const val PERSIST_FRAMES = 2

    /** Minimum milliseconds between two detections (33 = about 30 per second at most). */
    const val MIN_FRAME_MS = 33L

    /** True when the centre of a box (as a fraction of the screen) sits in a HUD area. */
    fun inHud(cx: Float, cy: Float): Boolean =
        (cx in 0.20f..0.80f && cy > 0.74f) ||   // hotbar + health + hunger bars
        (cx < 0.26f && cy > 0.55f)              // FPS text + movement D-pad (bottom-left)
}
