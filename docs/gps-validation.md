# GPS validation and distance accounting

This branch introduces one platform-independent GPS validation core used by the main screen and FloatingService. Each independent measurement stream owns its own filter/accumulator state.

## Accepted GPS fix

A fix is rejected when:
- coordinates are non-finite or outside latitude/longitude ranges;
- horizontal accuracy is missing, invalid, or worse than 45 m;
- the elapsed-realtime timestamp is invalid, older than 15 seconds, or more than 2 seconds in the future;
- reported speed is negative, invalid, or above 65 m/s;
- timestamps move backwards;
- displacement within a segment exceeds the plausible movement envelope.

The plausible movement envelope is max(25 m, elapsed seconds × 65 m/s + capped accuracy allowance). A gap longer than 15 seconds is accepted as a new segment with zero distance across the gap.

## Distance

- Main-screen and widget trip measurements use a 2.5 m movement deadband.
- Measurement time starts on the first accepted fix and uses Android monotonic elapsed time. Wall-clock time is retained only as the history entry timestamp.
- Radar-pass distance is counted only while the accepted fix remains inside the recorded route corridor. Leaving the corridor clears the intermediate point so an off-route excursion is not connected to the re-entry fix.
- Cancelling an AUTO_ZONE pass stops the automatic measurement. A MANUAL measurement remains active.

## Route recording

The existing route JSON stores one continuous polyline. A GPS gap during recording, or a FloatingService restart while a recording is active, invalidates the recording. The UI refuses to save that track; start a new recording instead of creating a false straight connector between unrelated points.

## Standalone JVM tests

Run from the repository root with Kotlin compiler installed:

```bash
kotlinc app/src/main/java/com/example/avgspeed/GpsFixFilter.kt tools/gps-tests/GpsFixFilterSelfTest.kt -include-runtime -d gps-tests.jar
java -jar gps-tests.jar
```

The test harness covers invalid coordinates, missing/poor accuracy, stale/future fixes, excessive speed, non-monotonic timestamps, implausible jumps, long gaps, no distance bridging, and route-recording invalidation.
