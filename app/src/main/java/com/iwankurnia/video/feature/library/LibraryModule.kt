package com.iwankurnia.video.feature.library

import android.app.Application

/** Start-up wiring for the library track: the MediaStore video index and its observer. */
object LibraryModule {
    fun install(app: Application) {
        VideoIndex.init(app)
    }
}
