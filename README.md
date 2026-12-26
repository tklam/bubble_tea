# Bubble Tea

One Android bubble shooter for older players. Wordless, endless levels, no timer, no game over, no ads,
no permissions, no network.

The rule never changes: three or more touching bubbles of a colour pop, and each level is a drink order to fill.
The exercises are part of that one game and arrive one at a time:

| From level | Exercise | In the game |
|---|---|---|
| 1 | planning | choose among three bubbles and fill the order in few shots |
| 3 | memory | study the board, then some bubbles get lids |
| 4 | sequences | pop the colours in the order shown |
| 5 | arithmetic | amounts are written as sums, such as 2+5 |
| 7 | reasoning | work out the "?" that ends the sequence |

From level 8 they alternate and combine, at most two of memory, sequence and arithmetic at once.

Pick a bubble, touch the board to aim, tap the launcher to shoot. Undo is free; a hint (bulb) or another look
under the lids (eye) costs one step. Steps only affect the stars.

## Build

Needs JDK 17+ and the Android SDK with platform 36 and build-tools 37.0.0. Point `ANDROID_HOME` at the SDK.

    ./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew testDebugUnitTest   # rules, plus touch-driven play; pictures in app/build/screens

`Engine.kt` holds the rules and level generation (no Android code), `GameView.kt` the screens and touch,
`Art.kt` the drawing. Bump `Store.VERSION` when rules or level generation change.
