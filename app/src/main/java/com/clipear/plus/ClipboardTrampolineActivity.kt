package com.clipear.plus

import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager

/** Solo para copias desde apps permitidas. La lectura manual conserva su propia ventana. */
class ClipboardTrampolineActivity : ClipReaderActivity() {
    override val focusDelay = CopySignals.FOCUS_MS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.apply {
            setWindowAnimations(0)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            setGravity(Gravity.TOP or Gravity.START)
            setLayout(1, 1)
        }
    }
}
