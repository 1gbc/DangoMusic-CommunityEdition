package dangomusicce.client

import dangomusicce.DangoClient
import dangomusicce.DangoMusic
import dangomusicce.module.impls.music.DynamicIslandModule
import dangomusicce.module.impls.music.LyricsModule

/** One gesture owner for the lifetime of a pointer screen on any loader. */
class HudPointerSession {
    private enum class Gesture { REQUEST, PLAYER_CARD, ISLAND_DRAG, LYRICS }
    private var gesture: Gesture? = null
    private var waitForLeftRelease = false

    private val island get() = DangoMusic.instance.moduleManager.get(DynamicIslandModule::class.java)
    private val lyrics get() = DangoMusic.instance.moduleManager.get(LyricsModule::class.java)

    fun begin(leftDown: Boolean) {
        reset()
        // Opening a pointer screen with the button held must not activate a control.
        waitForLeftRelease = leftDown
    }

    fun hover(x: Int, y: Int) {
        val hidden = DangoClient.platform.hudHidden
        val onRequest = BilibiliRequestHud.isVisible(hidden) && BilibiliRequestHud.blocksPointer(x, y)
        pointAt(x, y, onRequest, island.allowsIslandHud(hidden))
    }

    private fun pointAt(x: Int, y: Int, onRequest: Boolean, islandVisible: Boolean): Boolean {
        val onIsland = islandVisible && !onRequest && island.playerCardAt(x, y)
        island.updateIslandHover(x, y, islandVisible && !onRequest)
        island.updatePlayerCardPointer(x, y, onIsland)
        if (onRequest || onIsland) lyrics.cockpitPointerMove(-1, -1) else lyrics.cockpitPointerMove(x, y)
        return onIsland
    }

    /** A null left button means motion or scrolling. All coordinates are framebuffer pixels. */
    fun input(x: Int, y: Int, left: Boolean? = null, wheel: Int = 0) {
        val hudHidden = DangoClient.platform.hudHidden
        val islandVisible = island.allowsIslandHud(hudHidden)
        val requestVisible = BilibiliRequestHud.isVisible(hudHidden)
        if (!islandVisible) {
            if (gesture == Gesture.ISLAND_DRAG || gesture == Gesture.PLAYER_CARD) {
                island.endPointerDrag()
                island.clearPlayerCardPointer()
                gesture = null
            }
        }
        if (!requestVisible && gesture == Gesture.REQUEST) {
            BilibiliRequestHud.cancelGesture()
            gesture = null
        }
        // The HUD layers are painted from cockpit lyrics to island to song requests.
        val onRequest = requestVisible && BilibiliRequestHud.blocksPointer(x, y)
        val onIsland = pointAt(x, y, onRequest, islandVisible)
        if (wheel != 0 && gesture == null) {
            when {
                onRequest -> BilibiliRequestHud.scroll(x, y, wheel)
                onIsland -> island.scrollPlayerCard(x, y, wheel)
                else -> if (!lyrics.cockpitPointerScroll(x, y, wheel) && requestVisible) {
                    BilibiliRequestHud.scroll(x, y, wheel)
                }
            }
        }
        if (left == null) {
            when (gesture) {
                Gesture.PLAYER_CARD -> island.movePlayerCard(x)
                Gesture.ISLAND_DRAG -> island.movePointerDrag(x, y)
                Gesture.REQUEST, null -> if (requestVisible) BilibiliRequestHud.movePointer(x, y)
                Gesture.LYRICS -> Unit
            }
            return
        }
        if (waitForLeftRelease) {
            if (!left) waitForLeftRelease = false
            return
        }
        if (left) {
            gesture = when {
                onRequest -> {
                    BilibiliRequestHud.press(x, y)
                    Gesture.REQUEST
                }
                onIsland && island.pressPlayerCard(x, y) -> Gesture.PLAYER_CARD
                islandVisible && island.clickIslandLock(x, y) -> null
                islandVisible && island.beginPointerDrag(x, y) -> Gesture.ISLAND_DRAG
                onIsland -> null
                lyrics.cockpitPointerPress(x, y) -> Gesture.LYRICS
                else -> null
            }
            return
        }
        val captured = gesture
        gesture = null
        when (captured) {
            Gesture.PLAYER_CARD -> island.releasePlayerCard(x, y, islandVisible && !onRequest)
            Gesture.ISLAND_DRAG -> {
                island.movePointerDrag(x, y)
                island.endPointerDrag()
            }
            Gesture.REQUEST -> if (requestVisible) BilibiliRequestHud.release(x, y)
            else -> Unit
        }
    }

    fun reset() {
        BilibiliRequestHud.cancelGesture()
        island.clearPlayerCardPointer()
        island.endPointerDrag()
        gesture = null
        lyrics.cockpitPointerMove(-1, -1)
    }
}
