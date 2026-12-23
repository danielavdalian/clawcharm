package app.clawcharm.shared.time

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Todo se ejecuta en el hilo principal. */
object AndroidTimer : Timer {
    private val h = Handler(Looper.getMainLooper())
    override val now get() = SystemClock.elapsedRealtime()
    override fun post(r: Runnable) { h.post(r) }
    override fun after(ms: Long, r: Runnable) { h.postDelayed(r, ms) }
    override fun cancel(r: Runnable) = h.removeCallbacks(r)
}
