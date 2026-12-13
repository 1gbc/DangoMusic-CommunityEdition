package dangomusicce.gfx

/** Render a local or shared projection inside [Gfx.guarded]. Never fall back to see-through effects. */
internal fun Gfx.drawFloatingLyrics(
    occlude: Boolean,
    exposure: Float,
    spread: Float,
    autoContrast: Boolean,
    draw: (glowing: Boolean) -> Unit,
) {
    fun prepare(recordGlowDepth: Boolean): Boolean {
        if (occlude) return world.beginDepthTested(recordGlowDepth)
        world.begin()
        return true
    }

    if (exposure > 0f && glow.available) {
        try {
            val started = if (occlude) glow.beginDepthTested(clipHalo = true) else glow.begin()
            if (started) {
                if (prepare(recordGlowDepth = occlude)) draw(true)
                glow.end(1f, 1f, 1f, exposure, spread)
            }
        } catch (error: Throwable) {
            glow.disable(error)
        }
        world.resync()
    }
    // If copying depth is unsupported, skip the effect and draw crisp text directly against the scene.
    val useContrast = autoContrast && if (occlude) contrast.beginDepthTested() else contrast.begin()
    try {
        if (prepare(recordGlowDepth = false)) draw(false)
    } finally {
        if (useContrast) {
            contrast.end()
            world.resync()
        }
    }
}
