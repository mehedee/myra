package com.mehedee.myra.tv

import android.app.Application
import coil3.SingletonImageLoader
import com.mehedee.myra.tv.ui.components.myraImageLoader
import com.mehedee.myra.tv.ui.model.LibraryUiSource
import com.mehedee.myra.tv.ui.sample.SampleLibrary

class MyraApplication : Application() {
  /** Sample data until the Room implementation replaces it. */
  val library: LibraryUiSource by lazy { SampleLibrary() }

  override fun onCreate() {
    super.onCreate()
    SingletonImageLoader.setSafe { myraImageLoader(this) }
  }
}
