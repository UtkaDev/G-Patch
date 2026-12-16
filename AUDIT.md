# Release review for 1.4.0-rc.1

## Scope and evidence

The previous repository and its working files were backed up privately before sanitization. The new history retains development commits with rewritten IDs. Compare forks before merging any earlier history. The offline scanner checks reachable Git objects, current files, the wrapper hash and APK entries against path, credential, device and private asset patterns. This is heuristic. It cannot certify every identifier or third-party binary.

The app manifest requests no Internet permission. Diagnostic capture is opt-in. Review exports before sharing. Google apps and external links use their own permissions. The settings provider checks host package names and rejects CRUD operations. The event monitor reads crash and ANR events and keeps local counters. Private builds can contain contact IDs, artwork and copyrighted sound files. Keep them out of releases. See THIRD_PARTY.md for attribution.

## Local verification

- Clean checkout, cached dependencies, JDK 21. Debug and unsigned release assembled. Lint reported 0 errors and 49 warnings, including reflection, exported provider and dynamic loading. Kotlin metadata is newer than the lint reader. Analysis coverage is limited. The Java test task has no unit sources.
- Isolated Android shell tests cover recent and expired feature attribution, unrelated processes, interrupted sound transactions, blocked recovery, Binder input and script syntax. These simulate decisions without crashing real hosts.
- Local sound pack on one ColorOS 16 phone. Checked tester UI and toggle, full boot and framework restart, 25 bind mounts, 67 indexed audio entries and two retained media selections. Counts do not confirm playback for every event. The final cleanup safeguard was installed afterwards.
- Crash buffer contained a battery process failure involving LuckyTool and a vendor camera provider failure around restart. Camera provider restarted. Causality remains unverified.

## Release blockers

Test all features both alone and together on spare hardware. Include real rollback, cold boot after interrupted installation, multi-hour memory profiling, actual event playback, upgrade and removal. Repeat on ColorOS 15 and 17 and other OEM variants. Review the 49 warnings and rerun with a compatible lint engine. Run CI and sign with the owner's release identity.

When attribution is ambiguous, the guard can quarantine multiple features on the same host. Individual crash attribution and complete removal are unverified. If stock URI restoration fails, imported media is retained. Reset tones manually before removal. A separate phone support installation may require its own cleanup. No public release tag has been issued.

## Publication after approval

Configure the protected release environment and GPATCH_KEYSTORE_BASE64 plus the three credential secrets listed in README.md. Only a manual run on main creates a signed archive. No workflow publishes a release.

```sh
git remote add origin https://github.com/OWNER/REPOSITORY.git
git push -u origin main
```
