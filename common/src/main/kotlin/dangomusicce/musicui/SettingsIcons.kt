package dangomusicce.musicui

import dangomusicce.ui.VectorIcon
import kotlin.math.cos
import kotlin.math.sin

/** Settings glyphs and schematic layers share the same 24-unit square. */
internal object SettingsIcons {
    data class DualLayerIcon(val base: VectorIcon, val ink: VectorIcon, val accentFill: Boolean = false)

    private const val CATEGORY_STROKE = 1.8f
    private const val WIREFRAME_STROKE = 1.15f
    private const val INK_STROKE = 1.5f

    val gear = VectorIcon.path(strokeWidth = CATEGORY_STROKE) {
        for (tooth in 0 until 6) {
            val center = tooth * 60.0 - 90.0
            for (point in 0 until 4) {
                val angle = Math.toRadians(center + when (point) {
                    0 -> -17.0
                    1 -> -12.0
                    2 -> 12.0
                    else -> 17.0
                })
                val radius = if (point == 1 || point == 2) 9.5 else 7.1
                val x = 12.0 + radius * cos(angle)
                val y = 12.0 + radius * sin(angle)
                if (tooth == 0 && point == 0) move(x, y) else line(x, y)
            }
        }
        close()
        circle(12.0, 12.0, 3.2)
    }

    val speaker = VectorIcon.path(strokeWidth = CATEGORY_STROKE) {
        move(3.0, 9.0)
        line(7.0, 9.0)
        line(12.0, 5.0)
        line(12.0, 19.0)
        line(7.0, 15.0)
        line(3.0, 15.0)
        close()
        move(15.6, 8.0)
        curve(18.3, 9.9, 18.3, 14.1, 15.6, 16.0)
        move(18.4, 4.8)
        curve(22.7, 8.1, 22.7, 15.9, 18.4, 19.2)
    }

    val lyricsLines = VectorIcon.path(strokeWidth = CATEGORY_STROKE) {
        move(4.0, 7.0)
        line(20.0, 7.0)
        move(4.0, 12.0)
        line(16.0, 12.0)
        move(4.0, 17.0)
        line(18.0, 17.0)
    }

    val hudFrame = VectorIcon.path(strokeWidth = CATEGORY_STROKE) {
        roundRect(3.0, 4.5, 18.0, 15.0, 3.0)
        move(7.0, 10.0)
        line(17.0, 10.0)
        move(7.0, 14.0)
        line(13.5, 14.0)
    }

    val users = VectorIcon.path(strokeWidth = CATEGORY_STROKE) {
        circle(9.0, 8.0, 3.2)
        move(2.8, 19.0)
        curve(2.8, 12.3, 15.2, 12.3, 15.2, 19.0)
        move(15.0, 5.2)
        curve(20.0, 3.3, 21.2, 11.0, 16.3, 11.0)
        move(16.9, 14.0)
        curve(19.4, 14.0, 21.2, 16.2, 21.2, 18.6)
    }

    val keyboard = VectorIcon.path(strokeWidth = CATEGORY_STROKE) {
        roundRect(2.2, 5.5, 19.6, 13.0, 2.7)
        for (x in listOf(6.5, 10.1, 13.9, 17.5)) {
            move(x, 10.0)
            line(x + 0.05, 10.0)
        }
        move(7.5, 14.5)
        line(16.5, 14.5)
    }

    val moreDots = VectorIcon.path(filled = true) {
        circle(5.0, 12.0, 1.6)
        circle(12.0, 12.0, 1.6)
        circle(19.0, 12.0, 1.6)
    }

    val sliders = VectorIcon.path {
        move(3.5, 6.0)
        line(8.6, 6.0)
        move(12.4, 6.0)
        line(20.5, 6.0)
        move(10.5, 3.6)
        line(10.5, 8.4)
        move(3.5, 12.0)
        line(13.1, 12.0)
        move(16.9, 12.0)
        line(20.5, 12.0)
        move(15.0, 9.6)
        line(15.0, 14.4)
        move(3.5, 18.0)
        line(7.1, 18.0)
        move(10.9, 18.0)
        line(20.5, 18.0)
        move(9.0, 15.6)
        line(9.0, 20.4)
    }

    val eye = VectorIcon.path {
        move(2.7, 12.0)
        curve(8.9, 4.4, 15.1, 4.4, 21.3, 12.0)
        curve(15.1, 19.6, 8.9, 19.6, 2.7, 12.0)
        close()
        circle(12.0, 12.0, 2.4)
    }

    val backArrow = VectorIcon.path {
        move(19.0, 12.0)
        line(5.5, 12.0)
        move(11.0, 6.5)
        line(5.5, 12.0)
        line(11.0, 17.5)
    }

    val lock = VectorIcon.path {
        roundRect(6.0, 10.5, 12.0, 9.5, 2.0)
        move(8.5, 10.5)
        line(8.5, 7.8)
        curve(8.5, 2.8, 15.5, 2.8, 15.5, 7.8)
        line(15.5, 10.5)
    }

    val wall = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) {
            move(3.0, 6.0)
            line(21.0, 3.0)
            line(21.0, 17.0)
            line(3.0, 20.0)
            close()
            move(3.0, 10.5)
            line(21.0, 7.5)
            move(3.0, 15.3)
            line(21.0, 12.3)
            move(8.0, 5.2)
            line(8.0, 9.7)
            move(16.0, 13.1)
            line(16.0, 17.8)
        },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            move(6.5, 8.4)
            line(17.7, 6.5)
            move(6.5, 13.0)
            line(15.0, 11.6)
            move(6.5, 17.7)
            line(16.7, 16.0)
        },
    )

    val floating3d = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) {
            move(6.0, 8.0)
            line(12.0, 4.0)
            line(18.0, 8.0)
            line(18.0, 16.0)
            line(12.0, 20.0)
            line(6.0, 16.0)
            close()
            move(6.0, 8.0)
            line(10.2, 10.8)
            move(13.8, 10.8)
            line(18.0, 8.0)
            move(12.0, 14.5)
            line(12.0, 20.0)
        },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            move(9.1, 9.5)
            line(15.0, 9.5)
            move(7.6, 12.7)
            line(16.5, 12.7)
        },
    )

    val cockpit = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) {
            move(3.0, 16.0)
            line(3.0, 12.0)
            curve(9.0, 5.0, 15.0, 5.0, 21.0, 12.0)
            line(21.0, 16.0)
            move(4.8, 18.5)
            curve(9.6, 15.0, 14.4, 15.0, 19.2, 18.5)
        },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            move(5.7, 13.2)
            curve(9.9, 9.3, 14.1, 9.3, 18.3, 13.2)
            move(6.8, 15.7)
            curve(10.3, 12.7, 13.7, 12.7, 17.2, 15.7)
        },
    )

    val gravityRain = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) {
            move(4.2, 17.6)
            curve(4.2, 14.9, 19.8, 14.9, 19.8, 17.6)
            curve(19.8, 20.3, 4.2, 20.3, 4.2, 17.6)
            close()
            move(7.7, 17.6)
            curve(7.7, 16.2, 16.3, 16.2, 16.3, 17.6)
            curve(16.3, 19.0, 7.7, 19.0, 7.7, 17.6)
            close()
        },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            move(7.0, 4.2)
            line(7.0, 10.2)
            move(12.0, 3.4)
            line(12.0, 13.8)
            move(17.0, 5.8)
            line(17.0, 11.4)
            move(7.0, 12.5)
            line(7.0, 13.1)
            move(17.0, 13.6)
            line(17.0, 14.2)
        },
    )

    val both3dCockpit = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) {
            move(2.0, 8.8)
            line(6.7, 6.1)
            line(11.4, 8.8)
            line(11.4, 15.2)
            line(6.7, 17.9)
            line(2.0, 15.2)
            close()
            move(2.0, 8.8)
            line(5.2, 10.6)
            move(8.2, 10.6)
            line(11.4, 8.8)
            move(6.7, 13.7)
            line(6.7, 17.9)
            move(13.2, 15.7)
            line(13.2, 11.2)
            curve(16.1, 6.8, 19.1, 6.8, 22.0, 11.2)
            line(22.0, 15.7)
            move(14.3, 17.2)
            curve(16.5, 15.3, 18.7, 15.3, 20.9, 17.2)
        },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            move(4.6, 9.2)
            line(8.8, 9.2)
            move(3.6, 12.2)
            line(9.8, 12.2)
            move(14.7, 12.3)
            curve(16.6, 10.2, 18.6, 10.2, 20.5, 12.3)
            move(15.1, 14.7)
            curve(16.8, 13.0, 18.4, 13.0, 20.1, 14.7)
        },
    )

    val hidden = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) {
            move(3.0, 12.0)
            line(5.5, 9.7)
            line(8.5, 8.2)
            line(12.0, 7.6)
            line(15.5, 8.2)
            line(18.5, 9.7)
            line(21.0, 12.0)
            line(18.5, 14.3)
            line(15.5, 15.8)
            line(12.0, 16.4)
            line(8.5, 15.8)
            line(5.5, 14.3)
            close()
            circle(12.0, 12.0, 1.6)
        },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            move(5.5, 4.5)
            line(18.5, 19.5)
        },
    )

    // Wide island silhouettes sit in a centered band so square draw bounds keep strokes uniform.
    val islandCard = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) { roundRect(3.3, 6.8, 17.4, 10.4, 3.4) },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            roundRect(5.7, 10.0, 4.0, 4.0, 0.7)
            move(12.1, 10.6)
            line(17.9, 10.6)
            move(12.1, 13.4)
            line(16.4, 13.4)
        },
    )

    val islandMini = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) { roundRect(5.8, 8.6, 12.4, 6.8, 3.4) },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            move(9.0, 12.0)
            line(9.4, 12.0)
            move(12.1, 12.0)
            line(15.6, 12.0)
        },
    )

    val islandSlim = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) { roundRect(1.5, 9.1, 21.0, 5.8, 2.9) },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            roundRect(4.3, 11.3, 1.4, 1.4, 0.25)
            move(8.0, 12.0)
            line(13.8, 12.0)
            move(17.9, 12.0)
            line(19.7, 12.0)
        },
    )

    val islandLyric = DualLayerIcon(
        base = VectorIcon.path(strokeWidth = WIREFRAME_STROKE) { roundRect(2.5, 7.7, 19.0, 8.6, 3.8) },
        ink = VectorIcon.path(strokeWidth = INK_STROKE) {
            move(6.3, 10.7)
            line(17.7, 10.7)
            move(8.5, 13.4)
            line(15.5, 13.4)
        },
    )
}
