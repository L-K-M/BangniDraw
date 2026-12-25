package ch.lkmc.bangnidraw.engine.gl.platform

import android.util.Log

object GlLog {
    fun w(tag: String, msg: String) {
        Log.w(tag, msg)
    }

    fun i(tag: String, msg: String) {
        Log.i(tag, msg)
    }

    fun e(tag: String, msg: String, tr: Throwable?) {
        Log.e(tag, msg, tr)
    }
}
