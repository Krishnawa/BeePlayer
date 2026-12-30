package com.beeplayer.app

import android.content.Context
import com.beeplayer.app.engine.EarFeed
import com.beeplayer.app.engine.Heard
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * BeeEar: a small AI model that listens to songs on this phone. It is Google's YAMNet (Apache 2.0), trained on
 * two million sound clips. BeePlayer reads its opinion on 521 kinds of sound, and its 1024-number fingerprint.
 */
class Ear private constructor(context: Context) {
    private val model: Interpreter
    private val names = context.assets.open("bee_ear.txt").bufferedReader().readLines()
    private val scores = Array(1) { FloatArray(521) }
    private val print = ByteBuffer.allocateDirect(1024).order(ByteOrder.nativeOrder())

    init {
        val file = context.assets.openFd("bee_ear.tflite")
        val bytes = file.createInputStream().channel.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.declaredLength)
        model = Interpreter(bytes, Interpreter.Options().setNumThreads(2))
    }

    /** Listens to one song. Feed it sound, then ask for the result. */
    inner class Session {
        private val sum = DoubleArray(521); private val style = DoubleArray(1024); private var n = 0
        val hear: (FloatArray) -> Unit = { piece ->
            synchronized(this@Ear) {
                print.rewind()
                model.runForMultipleInputsOutputs(arrayOf<Any>(piece), mapOf(0 to scores, 1 to print))
                for (i in sum.indices) sum[i] += scores[0][i].toDouble()
                for (i in style.indices) style[i] += print.get(i) + 128.0
            }
            n++
        }

        fun result(): Heard? {
            if (n < 4) return null
            val tags = (STYLES + INSTRUMENTS).filter { sum[it] / n > .035 }.sortedByDescending { sum[it] }.take(3)
                .map { names[it].removeSuffix(" music").substringBefore(',').substringBefore(" (").replaceFirstChar { c -> c.uppercase() } }
            android.util.Log.i("bee", "heard $n pieces, moods ${(0 until 6).joinToString(" ") { "%.4f".format(sum[271 + it] / n) }}, $tags")
            return Heard(FloatArray(6) { (sum[271 + it] / n).toFloat() }, ByteArray(1024) { (style[it] / n).toInt().coerceIn(0, 255).toByte() }, tags)
        }
    }

    companion object {
        /** Styles in the model's list, without vague ones such as "Theme music". */
        private val STYLES = (211..260).filter { it !in setOf(249, 255, 259, 260) } + listOf(266, 269)
        private val INSTRUMENTS = listOf(24, 25, 135, 136, 138, 143, 148, 149, 150, 153, 158, 165, 179, 182, 186, 188, 191, 192, 194, 203, 204)
        @Volatile private var one: Ear? = null
        private var broken = false
        /** Null when this phone cannot run the model. Moods then use measurements alone. */
        @Synchronized fun of(context: Context): Ear? = one ?: if (broken) null else
            try { Ear(context.applicationContext).also { one = it } } catch (e: Throwable) { android.util.Log.e("bee", "BeeEar did not start", e); broken = true; null }
    }
}
