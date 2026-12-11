package com.meteocool.shared.radar

import kotlin.concurrent.Volatile

/**
 * Measurement lines for the radar tile path, so a measurement needs no temporary log patches. Off unless the
 * debug setting `map.debug.radar_trace` is on (read when the map starts); then every [line] is printed as
 * `MCT <text>`, which the measuring scripts (`brief.py`) read from logcat (`adb logcat -s System.out`).
 *
 * The lines, by the word after `MCT`:
 * - `step-start tile= forecast= step= nets= inView=`: the map is told to show a frame;
 * - `step-held cached= ms= tile= forecast= [drag=true]`: that frame is drawn (`cached`: without waiting for its tiles;
 *   `drag`: a finger is on the needle, so it is drawn at once, tiles in or not);
 * - `ask`, `hit`, `local` with `r=` (the map asked, not a prefetch) and the URL: a tile fetched, from the cache,
 *   or answered without a request;
 * - `got r= ms= <load> <url>`: an `ask` answered;
 * - `net status= head= body= in= out= slow= procUs= decUs= cutUs= paintUs= encUs= cut= <url>`: a download and
 *   the CPU spent on it (`dec` read, `cut` mask and cut, `enc` write; `paint` is part of `enc` now);
 * - `prefetch-end`: a prefetch finished;
 * - `loop-prefetch start frames= tiles=`, then `done ms=` (or `cancelled ms=`): the whole loop's tiles fetched when play starts;
 * - `comp parts= partial= fetch= ms= workUs= in= out= <key>`: a composed tile made (setting `map.radar.composer`):
 *   the wait for its parts, the whole time, and the CPU spent reading, composing and writing it; `comp none`: none
 *   of its parts arrived. On that path `ask`, `hit` and `got` name the composed tile's key instead of a URL.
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
