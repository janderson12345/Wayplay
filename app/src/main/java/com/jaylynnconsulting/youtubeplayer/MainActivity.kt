package com.jaylynnconsulting.youtubeplayer

import android.app.Activity
import android.os.Bundle

/** The app's one screen, on the phone and (parked) in the car. The player goes into its video_frame. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
    }
}
