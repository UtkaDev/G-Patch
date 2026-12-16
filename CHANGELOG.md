# Changelog

## 1.4.0-rc.2 (pre-release)

- Adapt dock removal, drag routing and close animation lookup to OplusLauncher 17.5.5.
- Import the original Pixel Stock Sounds v1.0 ZIP locally from the sound switch. Validate audio hashes before activation and replace unresolved title references without re-encoding.

## 1.4.0-rc.1 (pre-release)

- Recover the Pixel audio toggle and mounts across Android restarts. Preserve files when Settings rejects restoring a URI.
- Add a root-side crash monitor, recovery controls and OEM class discovery.
- Separate local audio and community data from public builds. Add tester and source controls.
- Make diagnostic capture opt-in and add offline history checks.
