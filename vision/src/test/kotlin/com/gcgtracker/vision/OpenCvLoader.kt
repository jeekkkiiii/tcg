package com.gcgtracker.vision

/** Loads the desktop OpenCV natives (openpnp build) once per test JVM. */
object OpenCvLoader {
    private val loaded by lazy { nu.pattern.OpenCV.loadLocally() }

    fun loadForJvm() = loaded
}
