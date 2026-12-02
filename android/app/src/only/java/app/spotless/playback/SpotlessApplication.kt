// Compiled ONLY in `-Ponly=…` builds that leave the playback package out (app/build.gradle.kts):
// the manifest names this class, so a filtered UI build still starts.
package app.spotless.playback

import android.app.Application

class SpotlessApplication : Application()
