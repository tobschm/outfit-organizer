# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Run

There is no `gradlew` wrapper script in the repo. Use the locally installed Gradle 8.13 (the path is hardcoded in `build.bat`). `local.properties` is not committed: set `ANDROID_HOME` (SDK at `%LOCALAPPDATA%\Android\Sdk`) or create `local.properties` with `sdk.dir`.

```bat
# Build debug APK
build.bat

# Other tasks: call the same gradle.bat as build.bat with the task name
<gradle.bat from build.bat> installDebug
<gradle.bat from build.bat> assembleRelease   # R8 + resource shrinking, signed with the debug key
<gradle.bat from build.bat> lint
```

Judge performance only in the release build: Compose in debug is much slower.

No test suite is configured. Lint is the primary static analysis tool.

## Architecture

Single-activity Android app (Kotlin + Jetpack Compose) for organizing outfit photos with tag-based filtering.

**Stack:** Kotlin 2.0.21, Compose BOM 2024.09.03, Room 2.6.1, Coil 2.7.0, KSP, AGP 8.13.2, Gradle 8.13  
**Namespace:** `de.schmelzle.outfitorganizer` | Min SDK 26, Target/Compile SDK 35

### Layer overview

```
MainActivity
  └── OutfitScreen          ← single screen composable; owns no state
        └── OutfitViewModel ← AndroidViewModel; exposes StateFlow / LiveData
              └── OutfitRepository
                    ├── OutfitDao (Room)
                    └── ImageStorage (internal files dir)
```

**Data flow:**
1. `OutfitViewModel` collects `Repository.allOutfits: Flow<List<Outfit>>` and applies tag filtering in-memory (AND logic — all active tags must match). It exposes `gallery: StateFlow<GalleryContent>` (list plus the filters that produced it), which `OutfitGallery` uses to scroll to the top on a filter change.
2. `OutfitScreen` renders filtered outfits through `OutfitGallery` (2-column grid of `OutfitCard`s). `showImportDialog` is local `remember` state in `OutfitScreen`, not in the ViewModel.
3. Tapping a card opens `ImageDetailOverlay` (full-screen viewer with swipe navigation across the filtered list). `showNext()`/`showPrevious()` close the overlay when navigating past the first/last item.
4. The FAB / top-bar add button opens `ImportDialog`, which immediately auto-launches the system photo picker; cancelling the picker dismisses the dialog without showing tag UI.
5. Delete removes the DB row, the copied image and its thumbnail via `ImageStorage.delete()`.
6. Images: originals are in `filesDir/outfits/<uuid>.jpg` (path in the DB). Grid thumbnails (JPEG covering at least 720×960 where the original allows, long edge capped at 2000 px, EXIF orientation applied, transparency flattened to white) are in `outfits/thumbs_v2/<uuid>.jpg`, derived from the original path via `ImageStorage.thumbPathFor()` and not stored in the DB. They are created on import; `OutfitViewModel.init` backfills missing ones. `OutfitCard` falls back to the original if the thumbnail is missing. If thumbnail generation changes, bump `THUMB_DIR` and delete the old directory so the backfill rewrites everything.

### Key files

| File | Role |
|------|------|
| `app/src/main/java/.../ui/OutfitViewModel.kt` | All business logic: filter, select, import, delete |
| `app/src/main/java/.../data/OutfitRepository.kt` | Maps `OutfitEntity` ↔ `Outfit`; insert/delete |
| `app/src/main/java/.../data/OutfitDatabase.kt` | Room singleton (`outfits.db`, version 1) |
| `app/src/main/java/.../data/OutfitEntity.kt` | Tags stored as comma-separated string |
| `app/src/main/java/.../model/Tag.kt` | Enum: `FRUEHLING`…`SWEAT_PROOF`; each has a `.label` with German display name |
| `app/src/main/java/.../util/ImageStorage.kt` | Copies URI → app internal storage, creates thumbnails, deletes files (all `suspend` on IO) |
| `app/src/main/java/.../ui/components/` | All Compose UI components |
| `gradle/libs.versions.toml` | Central version catalog for all dependencies |

### Permissions

`READ_MEDIA_IMAGES` (Android 13+) with `READ_EXTERNAL_STORAGE` fallback declared in the manifest. Runtime permission handling is in `OutfitViewModel`.

### Gotchas

- **Tag persistence:** tags are stored as `Tag.name` joined by commas, and unknown names are silently dropped on read (`tagsByName` lookup in `OutfitRepository`). Adding a tag is safe; renaming or removing an enum constant silently strips it from existing outfits.
- **Room schema:** `OutfitDatabase` is at version 1 with `exportSchema = false` and no migrations or destructive fallback. Any entity change needs a version bump plus a `Migration`, or the app crashes on upgrade.
- **Compose stability:** `Outfit` is `@Immutable` so grid cards skip recomposition when the DB re-emits. Keep it immutable, and keep `key = outfit.id` in `OutfitGallery`.
- **Version:** bump `versionCode`/`versionName` in `app/build.gradle.kts` for releases (currently 2 / 1.1).
