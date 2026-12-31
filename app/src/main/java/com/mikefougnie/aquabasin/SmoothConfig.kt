package com.mikefougnie.aquabasin

import android.opengl.GLSurfaceView
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

/** Asks for a precise depth buffer and smoothed edges, falling back on phones without them. */
class SmoothConfig : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        for ((depth, samples) in listOf(24 to 4, 24 to 0, 16 to 0)) {
            val wanted = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, depth,
                EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0,
                EGL10.EGL_SAMPLES, samples,
                EGL10.EGL_RENDERABLE_TYPE, 4, // OpenGL ES 2
                EGL10.EGL_NONE
            )
            val found = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (egl.eglChooseConfig(display, wanted, found, 1, count) && count[0] > 0) return found[0]!!
        }
        error("No usable OpenGL ES 2 configuration")
    }
}
