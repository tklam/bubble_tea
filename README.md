# Bubble Tea

One Android bubble shooter for older players. Wordless, endless levels, no game over, no ads,
no permissions, no network.

Pop three or more touching bubbles of the current colour in the row at the top, then the next colour, until the
row is done. That is the only rule. The thinking is in picking one of three bubbles, setting up the next colour,
and, on every other level from 11, working out the "?" that ends a repeating pattern (one wrong guess reveals it).

The game shows its rule instead of explaining it: the current colour appears as three touching bubbles, matching
bubbles on the board glow, and popped ones fly up into the row.

Every fourth level from 8 trains memory: a few bubbles with a "?" badge get lids once the first shot is fired. Two of
them are always the second colour in the row. A shot that touches a lid opens it,
and every 4 seconds one lid lifts for a moment as a reminder.

From level 2 a bar drains while playing. Finishing sooner earns up to three stars, but one is always earned and
time never ends a level. The clock waits for the first touch and pauses during shots, hints and absences.

Pick a bubble, touch the board to aim, lift to shoot; slide down to cancel. Undo and hints are free, and a hand
points the way in level 1 and whenever the player has been stuck for 12 seconds.

## Build

Needs JDK 17+ and the Android SDK with platform 36 and build-tools 37.0.0. Point `ANDROID_HOME` at the SDK.

    ./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew testDebugUnitTest   # rules, plus touch-driven play; pictures in app/build/screens

`Engine.kt` holds the rules and level generation (no Android code), `GameView.kt` the screens and touch,
`Art.kt` the drawing. Bump `Store.VERSION` when rules or level generation change.
