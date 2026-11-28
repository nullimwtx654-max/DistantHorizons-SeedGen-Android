# Distant Horizons + Native SeedGen (Android / NeoForge 1.21.1)

A performance-focused fork of **Distant Horizons 3.3.5-dev** for **Minecraft 1.21.1 (NeoForge 21.1.x)** built to run smoothly on Android launchers (MojoLauncher / Pojav / OpenLTW over OpenGL ES 3.2, ARM64 / Mali GPUs) with low RAM budgets.

## What's Changed

- **Native Android Bionic Support**
  - Bundles `org.xerial:sqlite-jdbc:3.53.2.1:natives-android` (`Linux-Android/aarch64/libsqlitejdbc.so`) relocated cleanly for Android.
  - Automatically falls back to pure-Java `LZMA2` compression when native `zstd-jni` (glibc) is unavailable on Android.
- **Built-in Native SeedGen LOD Generator**
  - Replaces slow full-chunk distant generation with `NativeSeedGenWorldGenerator`, sampling Minecraft's exact `NoiseBasedChunkGenerator.getBaseHeight` on a 4-block noise-cell grid so island coastlines, mountains, and sea level match real chunks.
  - Includes multi-variant 3D tree templates (`SeedTreeTemplates`) for near/mid LODs, leaves-only canopy profiles for far LODs, biome-accurate surface blocks (moss, podzol, badlands terracotta, beaches), and frozen-ocean icebergs, sea-ice floes, and ice spikes.
- **6-Chunk Real Render Distance Cap + 32-Chunk LOD Horizon**
  - Caps real Minecraft/Sodium client + integrated server view distance at **6 chunks** (`realRenderDistanceCap`) while extending LODs to **32 chunks** with sky-matched horizon fog (`0.55 → 0.98`).
- **Mobile / OpenLTW Rendering Fixes**
  - Removes Bayer checkerboard dithering from terrain shaders and disables SSAO/TAA/vanilla fade on Android.
  - Fixes `MixinFogRenderer` far-fog constants (`16384` / `32768`) to stay within Mali FP16 `mediump` range, preventing translucent water fog-plane glitches at grazing angles.
  - Adjusts radial `uClipDistance` for wide mobile aspect ratios (e.g., 20:9) so LODs don't bleed under real translucent water.
- **Mod Compatibility**
  - Preserves `ClientRenderState.<init>` config lookup bytecode for compatibility with **The Broken Script (`thebrokenscript 2.0.3+`)**.

## Building via GitHub Actions

Push this repository to GitHub (on `main` or `master`, or trigger **Actions → Build Distant Horizons (NeoForge 1.21.1 Android) → Run workflow**).

The workflow (`.github/workflows/build.yml`) automatically:
1. Sets up JDK 21 and Python 3.12 (`lief==0.16.7`, `requests==2.32.3`) for native SQLite relocation.
2. Runs `./gradlew :neoforge:build -PmcVer=1.21.1 --no-daemon`.
3. Uploads the compiled `DistantHorizons-neoforge-*.jar` to workflow artifacts and publishes a GitHub Release.

## Installation & Compatibility Notes

- Drop the built `DistantHorizons-neoforge-*.jar` into your instance's `mods/` folder alongside **Sodium 0.8.x** for NeoForge 1.21.1.
- **Do not run standalone `SeedHorizon` alongside this mod** — Native SeedGen is already built in, and running both at once causes overlapping LODs and visual artifacts.
- On existing worlds, delete the old `DistantHorizons.sqlite` database if you want previously generated LODs to regenerate with the updated coastlines and ice structures.

## License

Licensed under the **GNU Lesser General Public License v3.0 (LGPL-3.0)**, matching upstream [Distant Horizons](https://gitlab.com/distant-horizons-team/distant-horizons).
