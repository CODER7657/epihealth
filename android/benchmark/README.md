# App benchmarks

Connect an unlocked Android phone in portrait mode. From `android`, run:

```powershell
.\gradlew.bat :benchmark:connectedBenchmarkAndroidTest
```

The benchmark build is minified like a release, but like a debug build it uses the
server on this computer (port 8010). For another one, add
`-PepihealthApiUrl=https://your-server.example`. Never publish this build. The
scroll test needs a server with enough zones to scroll.

Use a cheap physical phone to check the budgets. An emulator does not stand for
a cheap phone.

## Budgets

- Show words in under 1 second on a cold start. Read `timeToInitialDisplayMs` and
  check that the test finds the visible EpiHealth text.
- Keep 95% of scroll frames under 16 ms. Check `frameDurationCpuMs` at the 95th
  percentile for CPU frame time.
- Keep picture memory under 40 MB.
- Keep pictures under 6 MB in the APK.

`MemoryUsageMetric` is experimental in Macrobenchmark 1.4.1. Check the picture
memory and APK size budgets separately.
