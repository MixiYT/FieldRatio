# FieldRatio 1.28.6

A field-radio and NPC coordination mod for Minecraft Java 1.21.1, NeoForge 21.1.x and Superb Warfare 0.8.9.2 Hotfix.

## Download

[FieldRatio 1.28.6 JAR](dist/fieldradio-neoforge-1.21.1-1.28.6.jar) · [SHA-256](dist/SHA256SUMS)

Install the JAR in the instance's `mods` folder. Keep only one version of FieldRatio installed.

## Build and test

Use JDK 21. Run `gradlew.bat build` on Windows or `./gradlew build` on Linux/macOS. The new JAR is written to `build/libs`.

Use `runGameTestServer` for NeoForge integration tests in a separate test directory. Dependencies are resolved by Gradle; optional local overrides include `-PsbwJar=`, `-PkotlinJar=`, `-PtaczJar=` and `-PneoVersion=`.

See the [NPC guide](NPC-guide.md). FieldRatio is licensed under [GPL-3.0-only](COPYING); see also the [NeoForge template notice](TEMPLATE_LICENSE.txt).
