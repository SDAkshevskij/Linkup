package com.phoneuse.screen

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class DisclosureVisibilityTest {
    @Test
    fun disclosureRequiresEveryPixelOfTheNodeToBeOutsideTheOccluders() {
        val random = Random(57284)
        val display = Bounds(0, 0, 10, 10)
        repeat(2_000) {
            val label = rectangle(random)
            val overlays = List(random.nextInt(5)) { rectangle(random) }
            val visible = (label.left until label.right).flatMap { x ->
                (label.top until label.bottom).map { y -> x to y }
            }
            val expected = visible.isNotEmpty() && visible.all { (x, y) ->
                x in 0..9 && y in 0..9 && overlays.none { window ->
                    x in window.left until window.right && y in window.top until window.bottom
                }
            }
            assertEquals("label=$label, overlays=$overlays", expected, Occlusion.fullyVisible(label, display, overlays))
        }
    }

    private fun rectangle(random: Random): Bounds {
        val x = random.nextInt(-2, 12)
        val y = random.nextInt(-2, 12)
        return Bounds(x, y, x + random.nextInt(7), y + random.nextInt(7))
    }
}
