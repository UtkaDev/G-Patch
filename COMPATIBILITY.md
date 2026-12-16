# Compatibility

| Target | Evidence | Status |
| --- | --- | --- |
| ColorOS 15 | API 35 minimum, runtime probes | Untested |
| ColorOS 16 | One realme device, Android 16, KernelSU Next, LSPosed 2.2.2 | Partial local test |
| ColorOS 17 IN / CN | Static review of OplusLauncher 17.5.5 only | Untested |
| OPPO and OnePlus variants | Package candidates and runtime discovery | Untested |

Platform probes ROM properties and resolves moved classes by unique suffix. Individual hooks still depend on OEM signatures. Audio discovery searches mounted partitions by filename. Only owner storage is targeted. A matching SDK or a tester listing does not establish support. See [test details](AUDIT.md).
