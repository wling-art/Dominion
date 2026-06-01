# Dominion Packet UI Phase 3.5 — E2E Test Results

Date: 2026-06-01 19:40 UTC+8

## Summary

**6/7 versions pass** startup E2E verification. 26.x cannot be tested because the Paper 26 server
is not yet available through the public PaperMC API (alpha/beta builds only in Maven dev-bundle).

## Test Results

| Version | Result | Details |
|---------|--------|---------|
| 1.20.1  | ✅ PASS | Plugin loaded, 0 invalid container warnings |
| 1.21    | ✅ PASS | Plugin loaded, 0 invalid container warnings |
| 1.21.4  | ✅ PASS | Plugin loaded, 0 invalid container warnings |
| 1.21.6  | ✅ PASS | Plugin loaded, 0 invalid container warnings |
| 1.21.8  | ✅ PASS | Plugin loaded, 0 invalid container warnings |
| 1.21.9  | ✅ PASS | Plugin loaded, 0 invalid container warnings |
| 26.x    | ⚠️ SKIP | Paper 26 server not publicly available for E2E testing |

## v26 Compatibility Issue

### Problem
The v26 NMS module is compiled with Java 25 (class version 69). Paper's PluginRemapper in
versions <26 uses an ASM library that does not support class version 69.

```
[PluginRemapper] Encountered exception remapping plugins
java.lang.IllegalArgumentException: Unsupported class file major version 69
  at cn/lunadeer/dominion/v26/nms/FakeEntityFactoryImpl
```

### Root Cause
- Paper 26 API requires Java 25 (`toolchain.languageVersion.set(JavaLanguageVersion.of(25))`)
- v26 classes compile to class version 69 (Java 25)
- Paper 1.21/1.21.4 PluginRemapper uses ASM that only supports up to class version 65 (Java 21)
- The PluginRemapper scans ALL classes in the JAR during plugin loading, not just the ones being used
- Running the server with JDK 25 does NOT fix this — the issue is in Paper's internal ASM, not the JDK

### Solution
**v26 must be excluded from the production JAR** for backward compatibility with Paper <26.

In `build.gradle.kts`:
```kotlin
dependencies {
    // ... other versions ...
    // v26 excluded: Java 25 class files (version 69) break PluginRemapper on Paper <26
    // For 26.x servers, build with: implementation(project(path = ":versions:v26", configuration = "shadowRuntimeElements"))
}
```

### For 26.x Deployment
When Paper 26 becomes publicly available:
1. Uncomment the v26 dependency in build.gradle.kts
2. Build with `./gradlew shadowJar -PBuildFull=true`
3. The resulting JAR will work on 26.x but NOT on older Paper versions
4. Alternatively, maintain two JAR builds: one for <26 and one for 26+

## Build Configuration

- **JDK**: 21.0.11 (Temurin) for compilation and runtime
- **Gradle**: 9.1.0 with paperweight userdev 2.0.0-beta.21
- **Build**: `./gradlew shadowJar -PBuildFull=true`
- **Branch**: dev/packet-ui

## Test Methodology

Each version was tested by:
1. Starting a Paper server with the Dominion plugin (full JAR) + E2E test plugin
2. Waiting for server startup (max 600s)
3. Checking server logs for:
   - Dominion plugin loaded successfully
   - No Dominion-specific errors
   - No "invalid container" warnings
   - PacketUIManager initialization
4. Stopping the server

## Commits

- v26 dependency management: documented in build.gradle.kts
- E2E test script updated with correct JDK paths and version handling
