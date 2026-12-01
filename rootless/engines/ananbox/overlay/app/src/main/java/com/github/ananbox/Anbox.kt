package com.github.ananbox
import android.os.Parcel
import android.view.Surface
object Anbox {
    init { System.loadLibrary("anbox") }
    external fun stringFromJNI(): String
    external fun setPath(path: String)
    external fun initRuntime(width: Int,height: Int,dpi: Int): Boolean
    external fun startRuntime()
    external fun stopRuntime()
    external fun startContainer(proot: String): Int
    external fun stopContainer()
    external fun createSurface(surface: Surface)
    external fun destroySurface()
    external fun pushFingerDown(x: Int,y: Int,fingerId: Int)
    external fun pushFingerMotion(x: Int,y: Int,fingerId: Int)
    external fun pushFingerUp(fingerId: Int)
    external fun dumpLegacyParcel(parcel: Parcel,path: String): Boolean
}
