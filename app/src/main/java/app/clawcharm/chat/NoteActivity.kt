package app.clawcharm.chat

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager

/** Transparente y sin tocar nada: solo está para poder grabar y pedir la huella. */
class NoteActivity : Activity() {
    var busy = false
    private var started = false
    private val pass = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    override fun onCreate(b: Bundle?) { super.onCreate(b); window.addFlags(pass); setContentView(android.view.View(this)) }
    override fun onResume() { super.onResume(); if (!started) { started = true; NoteRecorder.attach(this) } }
    fun solid() = window.clearFlags(pass)
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) = NoteRecorder.allowed(this, r.firstOrNull() == PackageManager.PERMISSION_GRANTED)
    override fun onDestroy() { NoteRecorder.detach(this); super.onDestroy() }
}
