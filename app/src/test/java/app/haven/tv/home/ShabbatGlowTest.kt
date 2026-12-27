package app.haven.tv.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** The glow is drawn once small and scaled up: over any picture it must look like the gradients themselves. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShabbatGlowTest {
    @Test fun theBakedGlowLooksLikeTheGradients() {
        val v = ShabbatGlowView(RuntimeEnvironment.getApplication()).apply { visibility = View.VISIBLE; layout(0, 0, 1920, 1080) }
        for (under in listOf(Color.BLACK, Color.GRAY, Color.WHITE)) {
            val a = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { it.eraseColor(under); v.paintGlow(Canvas(it)) }
            val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { it.eraseColor(under); v.draw(Canvas(it)) }
            var worst = 0
            for (y in 0 until 1080 step 3) for (x in 0 until 1920 step 3) {
                val p = a.getPixel(x, y); val q = b.getPixel(x, y)
                worst = maxOf(worst, Math.abs(Color.red(p) - Color.red(q)), Math.abs(Color.green(p) - Color.green(q)), Math.abs(Color.blue(p) - Color.blue(q)))
            }
            println("glow over ${Integer.toHexString(under)}: worst difference $worst of 255")
            assertTrue("worst difference $worst", worst <= 3)
        }
    }
}
