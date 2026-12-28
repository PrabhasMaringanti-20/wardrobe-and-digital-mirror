package com.offlinewardrobe.app

import android.graphics.Bitmap

/**
 * Loads Robolectric's native graphics on the main thread before the app starts background work.
 * Without this, the database thread and the drawing thread can race to initialise it and abort the test JVM.
 */
class TestWardrobeApp : WardrobeApp() {
    override fun onCreate() {
        super.onCreate()
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocate(16))
    }
}
