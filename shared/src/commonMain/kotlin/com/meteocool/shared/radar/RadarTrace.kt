package com.meteocool.shared.radar

import kotlin.concurrent.Volatile

/**
 * Measurement lines for the radar tile path, so a measurement needs no temporary log patches. Off unless the
 * debug setting `map.debug.radar_trace` is on (read when the map starts); then every [line] is printed as
 * `MCT <text>`, which the measuring scripts (`brief.py`) read from logcat (`adb logcat -s System.out`).
 *
 * The lines, by the word after `MCT`:
 * - `step-start tile= forecast= step= nets=`: the map is told to show a frame;
 * - `step-held cached= ms= tile= forecast= [drag=true|deep=]`: that frame is drawn (`cached`: without waiting for its tiles;
 *   `drag`: a finger is on the needle, so it is drawn at once, tiles in or not);
 * - `ask`, `hit` with `r=` (the map asked, not a prefetch) and the composed tile's key: a tile composed or taken
 *   from the cache; `local r= composed/z/x/y`: a tile answered blank without a request; `ask-zoom z= was=`: the map
 *   asks at another tile zoom;
 * - `got r= ms= <load> <key>`: an `ask` answered;
 * - `prefetch-end composed=`: a prefetch finished;
 * - `loop-prefetch start frames= tiles=`, then `done ms=` (or `cancelled ms=`): the whole loop's tiles fetched when play starts;
 * - `comp parts= partial= fetch= ms= workUs= in= out= <key>`: a composed tile made: the wait for its parts, the
 *   whole time, and the CPU spent reading, composing and writing it; `comp none`: none of its parts arrived;
 * - `rezoom camera= tile=`: the map's tile zoom changed;
 * - `play-gate ready= ms= tile= expected= missing= mounted=`: playback waited for the next frame (`ready`: its
 *   places in view answered, not the quiet fallback) and how many frames are mounted.
 *
 * The setting has no switch in the app. On a debug build for Android, with the app stopped:
 * `adb shell run-as com.meteocool.mobile` and add `<boolean name="map.debug.radar_trace" value="true" />` to
 * `shared_prefs/com.meteocool.mobile_preferences.xml`; remove it again to turn it off.
 */
object RadarTrace {
    @Volatile
    var enabled: Boolean = false

    /** Where the lines go; tests swap it. */
    var sink: (String) -> Unit = ::println

    /** Prints `MCT` and [text] when [enabled]; [text] is not even built otherwise. */
    inline fun line(text: () -> String) {
        if (enabled) sink("MCT ${text()}")
    }
}
