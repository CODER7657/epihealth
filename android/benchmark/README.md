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

- Words in under 1 second after a cold start: `timeToInitialDisplayMs`. The test also checks that the words are there.
- 95% of the frames under 16 ms while the dial turns: `frameDurationCpuMs`, P95.
- Pictures under 40 MB in memory: `./measure.sh memory <package>`, the Graphics row. It also holds the screen itself.
- Pictures under 6 MB in the app: `./measure.sh size <apk>`.
