package icu.nullptr.polyglot.util

import android.util.Log
import icu.nullptr.polyglot.isModuleInitialized
import icu.nullptr.polyglot.module

private const val FALLBACK_TAG = "PolyglotYT"

fun logV(tag: String, message: String, tr: Throwable? = null) {
    if (isModuleInitialized()) {
        module.log(Log.VERBOSE, tag, message, tr)
    } else {
        Log.v("$FALLBACK_TAG:$tag", message, tr)
    }
}

fun logD(tag: String, message: String, tr: Throwable? = null) {
    if (isModuleInitialized()) {
        module.log(Log.DEBUG, tag, message, tr)
    } else {
        Log.d("$FALLBACK_TAG:$tag", message, tr)
    }
}

fun logI(tag: String, message: String, tr: Throwable? = null) {
    if (isModuleInitialized()) {
        module.log(Log.INFO, tag, message, tr)
    } else {
        Log.i("$FALLBACK_TAG:$tag", message, tr)
    }
}

fun logW(tag: String, message: String, tr: Throwable? = null) {
    if (isModuleInitialized()) {
        module.log(Log.WARN, tag, message, tr)
    } else {
        Log.w("$FALLBACK_TAG:$tag", message, tr)
    }
}

fun logE(tag: String, message: String, tr: Throwable? = null) {
    if (isModuleInitialized()) {
        module.log(Log.ERROR, tag, message, tr)
    } else {
        Log.e("$FALLBACK_TAG:$tag", message, tr)
    }
}
