package br.com.dennys.prova

import android.app.Activity
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.util.Log
import android.view.Surface
import android.view.WindowManager
import br.com.dennys.drone.DroneLink
import br.com.dennys.drone.UnavailableDrone
import br.com.dennys.live.Platform
import br.com.dennys.live.Quality
import br.com.dennys.live.Target
import br.com.dennys.skylive.LiveEngine

/** Transmite por 20 segundos uma barra em movimento para o servidor de teste do computador do GitHub. */
class ProvaActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val engine = LiveEngine(Painter()) { kind, text -> Log.i("PROVA", "$kind: $text") }
        engine.micAllowed = true
        engine.start(listOf(Target("1", Platform.OTHER, "Servidor de teste", "rtmp://10.0.2.2:1935/live", "teste")), Quality.GOOD)
        Thread {
            repeat(20) { Thread.sleep(1_000); val s = engine.state.value; Log.i("PROVA", "${s.targets.map { it.status }} ${s.micProblem.orEmpty()} ${s.ended.orEmpty()}") }
            engine.stop()
            Log.i("PROVA", "fim")
        }.start()
    }

    private class Painter : DroneLink by UnavailableDrone("prova") {
        @Volatile private var on = false
        private var thread: Thread? = null

        override fun attachVideo(surface: Any, width: Int, height: Int) {
            on = true
            thread = Thread {
                val p = Paint().apply { color = Color.YELLOW }
                var x = 0
                while (on) {
                    val c = (surface as Surface).lockHardwareCanvas()
                    c.drawColor(Color.rgb(0, 80, 160)); c.drawRect(x.toFloat(), 100f, x + 120f, height - 100f, p)
                    surface.unlockCanvasAndPost(c)
                    x = (x + 12) % width
                    Thread.sleep(33)
                }
            }.apply { start() }
        }

        override fun detachVideo(surface: Any) { on = false; thread?.join(1_000) }
    }
}
