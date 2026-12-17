# Compatibility

Version 1.0.0 uses the rc.7 implementation. Hardware checks below used development builds. The release APK includes the sound pack and excludes personal contact details.

| Target | Evidence | Status |
| --- | --- | --- |
| ColorOS 15 | API 35 minimum, runtime probes | Untested |
| ColorOS 16 | One realme device, Android 16, KernelSU Next, LSPosed 2.2.2 | Partial local test |
| ColorOS 17 IN / CN | Static review of OplusLauncher 17.5.5 only | Untested |
| OPPO and OnePlus variants | Package candidates and runtime discovery | Untested |

Platform probes ROM properties and resolves moved classes by unique suffix. Individual hooks still depend on OEM signatures. Audio discovery searches mounted partitions by filename. Only owner storage is targeted. A matching SDK or a tester listing does not establish support. See [test details](AUDIT.md).

## 1.4.0-rc.7 test notes

On one ColorOS 16 device with OplusLauncher 16.4.28, changing each of the three dock switches in both directions replaced the home PID. The search widget received content. SystemUI initialized the navigation, font and monochrome hooks. The local tester pack contains 93 audio files excluded from Git.

The isolated DexKit probe identified both back gesture handlers in OplusLauncher 17.5.5 without installing that APK. Actual rendering and gesture handling on ColorOS 17 and all behavior on ColorOS 15 remain unverified. Only a recognized active OEM home is restarted. The app combines rapid changes into one restart.
