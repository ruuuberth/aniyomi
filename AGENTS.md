# AGENTS.md

Aniyomi **anime-only fork** (production branch `main`, remote `ruuuberth/aniyomi`). Android anime client with an
mpv player. Kotlin, Jetpack Compose, Voyager navigation. Fork lineage: Mihon ← Tachiyomi. Multi-module Gradle,
JDK 17 (auto-provisioned via `gradle/gradle-daemon-jvm.properties` + foojay), compileSdk/targetSdk 36, minSdk 26.

**All manga functionality was removed (code, DB, UI, services). Do not reintroduce manga code.**

`README.md` is still upstream's and advertises the manga reader and manga trackers — it is not a spec of this
fork. This file plus the code is the source of truth.

## Editing this file (hard rule)

- **Never rewrite or overwrite `AGENTS.md` entirely** using whole-file replacement tools (such as `Write` / `write_file`).
- **Always make targeted modifications using surgical editing tools (`Edit`)**. Rewriting the whole file risks losing existing rules, domain context, and hard constraints recorded across past work.

## Git identity (hard rule)

- Commit as the GitHub account the CLI is authenticated as: `ruuuberth <77597261+ruuuberth@users.noreply.github.com>`.
  It is already set in this repo (`git config --local user.name` / `user.email`).
- Re-derive it from `gh` instead of hardcoding: `gh api user --jq '"\(.id)+\(.login)@users.noreply.github.com"'`
  (the account's real email is private, so use the `users.noreply.github.com` form).
- **Never copy another author's identity** — e.g. the author of the last commit on `main` — to get past git's
  "Author identity unknown". That publishes commits signed as somebody else and needs a history rewrite
  (`git rebase --exec "git commit --amend --no-edit --reset-author" main` + force-push + retagging).
- The config is repo-local: a fresh clone has no identity until you set it again. Verify with
  `git config --local --get user.email` before committing.

## Pull requests (hard rule)

- **Ask the user before merging a pull request.** A merge needs their explicit instruction in the conversation
  ("merge it", "mergea el PR"); green checks, a finished task or a general "go ahead" are not merge approval.
- Once the merge is approved: confirm the PR is `mergeable` and the required checks pass on the current head,
  merge it the way the repo does it (squash, so `main` keeps one commit per PR), and close the linked issue
  through the PR body (`Closes #N`) instead of closing it by hand.
- Opening the PR, pushing its branch and watching its checks are fine on their own; the merge is the user's call.

## Tests first and immutable (hard rule)

- **Write the test before the production code, never the other way round**: bug → failing regression test →
  fix; feature → test of the expected contract → implementation. Test and code land in the same push.
- **A written test is frozen.** When it goes red, change the production code. Never edit the assertion to match
  the code you happened to write, and never buy green with retries, `@Disabled`, sleeps or a "flaky" label.
- Tests must be deterministic: await the real result (`Deferred`, `StateFlow`, DB query) instead of racing a
  side effect. If the expected ordering cannot be awaited, the production contract is wrong — fix the code.
  `DefaultMigrationStrategy` fired `migrationCompletedListener` from a separate coroutine and made
  `MigratorTest` randomly red; it now awaits the listener in the returned `Deferred`. Keep it that way.
- `:data` JVM tests use `JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)` and must build `AnimeDatabase` with the
  same column adapters as `AppModule` (`Animehistory.Adapter`, `Animes.Adapter`, `Episodes.Adapter`), plus a
  fake `AnimeDatabaseHandler` that runs the blocks directly — see `AnimeExtensionStoreRepositoryImplTest`.

## Commands

Verification is split into three independent workflows, each running on PRs and on pushes to `main`
(also `workflow_dispatch`), so a format failure no longer hides compile or test results:

- `.github/workflows/format.yml` ("Format") → `./gradlew spotlessCheck`.
- `.github/workflows/build.yml` ("Build") → `./gradlew assembleRelease` + `assembleEs -Pdisable-code-shrink`
  (both with `-Penable-updater` on branch pushes, without it on PRs), uploads the unsigned APK and mapping.
- `.github/workflows/test.yml` ("Tests") → `./gradlew --continue :app:testReleaseUnitTest
  :domain:testReleaseUnitTest :data:testReleaseUnitTest :core:common:testReleaseUnitTest`, with a 20-minute job
  timeout.

Both compile the published variant, so a `build.gradle.kts` change to the `es` build type is validated on
every PR. The tag-signed upstream release steps were dropped with the old combined workflow: they were gated
on `aniyomiorg/aniyomi` and could never run here — this fork publishes through `anime_only_release.yml`.

`.github/workflows/opencode-review.yml` ("OpenCode Review") is not a check: it delegates to the reusable
`ruuuberth/engineering-standards/.github/workflows/opencode-review.yml` (pinned by commit SHA) after "Format"
completes on a PR, or on an `/open-code-review` comment, to post LLM review comments. It needs the
`OCR_LLM_URL`/`OCR_LLM_AUTH_TOKEN` secrets and the `OCR_LLM_MODEL`/`OCR_LLM_USE_ANTHROPIC` variables, and
skips itself while `OCR_LLM_MODEL` is empty. `workflow_run` only fires from the default branch, so it is
inactive until merged to `main`.

```sh
./gradlew spotlessCheck        # ktlint 1.7.0 via Spotless; spotlessApply to fix
./gradlew assembleDebug        # fast local build
./gradlew assembleEs -Pdisable-code-shrink  # the published variant, without R8 (faster)
./gradlew --continue :app:testReleaseUnitTest :domain:testReleaseUnitTest \
  :data:testReleaseUnitTest :core:common:testReleaseUnitTest  # unit tests (what CI runs)
./gradlew :domain:testReleaseUnitTest --tests "eu.kanade.tachiyomi.extension.anime.model.SelectLatestAnimeExtensionsTest"
./gradlew assembleRelease -Penable-updater          # release parity w/ CI updater builds
./gradlew assembleRelease -Pdisable-code-shrink     # release without R8 (much faster)
```

- R8 minification is ON by default for release (`Config.enableCodeShrink` = `!disable-code-shrink`); `assembleRelease`
  is slow without `-Pdisable-code-shrink`. Build-config flags map to `-P` properties: `enable-updater`,
  `disable-code-shrink`, `include-dependency-info` (`buildSrc/src/main/kotlin/mihon/buildlogic/BuildConfig.kt`).
- Build types: `debug`, `release`, `preview` (release-like, debug-signed, `.debug` appId suffix), `es` (the
  published build: own app id `com.ruuuberth.aniyomi.es`, signed with the project's key), `benchmark`.
- Unit tests live in `app/src/test` (migration + HLS downloader + installer cancellation/session cleanup),
  `domain/src/test`, `data/src/test` (extension store) and `core/common/src/test` (JUnit Platform + kotest/mockk,
  `useJUnitPlatform()` from `buildSrc/.../ProjectExtensions.kt`). `mockwebserver` is in the shared `test`
  version-catalog bundle, used by `app/src/test/.../HlsDownloaderTest.kt`.
- CI lists those four test modules explicitly. If another module gains `src/test`, add its `testReleaseUnitTest`
  task to `.github/workflows/test.yml` in the same change so it cannot be skipped silently.
- Maven Central (`repo.maven.apache.org`) answers HTTP 429 to shared CI egress IPs. Two mitigations, keep both:
  every repository block (`settings.gradle.kts` pluginManagement + dependencyResolutionManagement,
  `buildSrc/build.gradle.kts`) lists the Google mirror `https://maven-central.storage-download.googleapis.com/maven2/`
  **before** `mavenCentral()`, and each CI workflow caches `~/.gradle/caches/modules-2` with `actions/cache`
  keyed on `gradle/*.versions.toml` (plus a prefix restore key), excluded from setup-gradle's own cache via
  `gradle-home-cache-excludes` — the default setup-gradle key hashes build scripts, so it misses on every build
  file edit. A 429 despite both is transient → `gh run rerun <id> --failed`.
- **Lint, compilation and tests run in GitHub Actions.** Push the branch and let CI verify; `Format`, `Build`
  and `Tests` run in parallel; `Anime-only fast compile` (`:app:compileReleaseKotlin` + `assembleDebug`) is the
  quick push-to-`main` loop. Inspect with `gh pr checks <n>` / `gh run view <id> --log-failed`.
- A local `./gradlew` run is only usable when the machine actually has an Android SDK. Never assume one, never
  report a build, lint or test result you did not run yourself, and never describe the machine's software in
  this file: that is environment context for the session, not a rule for the project. Without an SDK, local
  verification is limited to cheap syntax validation: `git diff --check`, parsing `*.toml`, and
  XML parsing of `AndroidManifest.xml`.
- `app/src/main/java/eu/kanade/presentation/util/ExceptionFormatter.kt` has one pre-existing
  `context-receiver-list-wrapping` violation that upstream CI tolerates — leave it alone.

## Architecture

Layering: `domain` (use cases + repository interfaces) → `data` (repo impls, SQLDelight) → `app` (screens, DI
wiring). Extension API lives in `source-api`; `presentation-core`/`presentation-widget` hold shared Compose UI.

- **Anime-only**: no `.manga` subpackages exist. Manga code, manga DB, readers, trackers, extension
  loaders/installers, widgets and backup models were deleted — don't recreate them. Anime naming is
  authoritative (`anime`, `episode`, `season`).
- **DI is Injekt** (not Hilt/Koin). Modules registered in `app/src/main/java/eu/kanade/tachiyomi/App.kt`:
  `AppModule`, `PreferenceModule`, `DomainModule` (in `eu/kanade/domain/`).
- **Navigation**: Voyager screens + ScreenModel ViewModels in `app/.../ui/<feature>/`; pure Compose UI in
  `app/.../presentation/<feature>/`. Exception: `PlayerActivity` (mpv via `AniyomiMPVView`) is a plain Activity.
- **Strings (moko-resources)**: edit ONLY the `base/` locale files. Shared strings → module `:i18n`
  (`MR.strings.*`); anime-only strings → module `:i18n-aniyomi` (`AYMR.strings.*`, import
  `tachiyomi.i18n.aniyomi.AYMR`). All other locales are Weblate-managed — never hand-edit. Legacy manga-named
  `MR.strings.*` keys still exist (e.g. `remove_manga`, `manga_download`, `manga_cover`) and are intentionally
  reused for anime UI — never rename or delete them. The launcher name (`app_name`) is in
  `i18n/src/commonMain/moko-resources/base/strings.xml` (currently "Aniyomi [ES]").
- **Databases (SQLDelight)**: one database in `:data` — anime `AnimeDatabase` (package `tachiyomi.mi.data`,
  schema in `data/src/main/sqldelightanime/`, migrations in `data/src/main/sqldelightanime/migrations/*.sqm`,
  latest `138.sqm`). The manga `Database` (`data/src/main/sqldelight/`) is deleted; schema changes need a new
  numbered `.sqm`.
- **Native player libs** (mpv, ffmpeg-kit, TorrServer) are prebuilt JitPack artifacts from separate repos
  (e.g. `aniyomiorg/aniyomi-mpv-lib`) — not buildable from here.
- **Extensions** are runtime-loaded APKs from separate repos: this fork's catalogue is
  `ruuuberth/anime-extensions`, published to `ruuuberth/anime-repo` (lib 16). Compatibility is gated by
  `SUPPORTED_LIB_VERSIONS` in `app/.../extension/anime/util/AnimeExtensionLoader.kt`.

## Conventions

- Gradle version catalogs are split across five TOMLs in `gradle/` (`libs`, `kotlinx`, `androidx`, `compose`,
  `aniyomi`); accessors are unqualified in .kts (`libs.x`, `compose.x`, `androidx.x`, `kotlinx.x`, `aniyomilibs.x`).
- `TYPESAFE_PROJECT_ACCESSORS` is on: reference modules as `projects.domain`, `projects.i18nAniyomi`, etc.
- ktlint rules live in `.editorconfig` (intellij_idea style, max line 120, trailing commas allowed, Composable
  naming exempt). A file holding a single top-level declaration must be named after it (e.g. `ArchiveAnime.kt`).
  Imports must be lexicographically ordered.
- `versionName`/`versionCode` live in `app/build.gradle.kts` `defaultConfig`; each release adds a `CHANGELOG.md`
  entry (sections: Added/Changed/Improved/Removed/Fixed/Other).

## Code comments (hard rule)

- **No comments in code.** No line, block, KDoc or docstring comments in Kotlin, shell or any other source file. Agents
  read this source and must not take a comment as the source of truth over the implementation; names, types and tests
  carry the meaning. If code needs a comment to be understood, fix the code: rename the symbol, extract a function, add a
  type or a test.
- Anything that explains a change, a decision or a "why" belongs in the commit message, the issue or the PR, not in the
  source.
- When editing a file that already has comments, do not add new ones; remove one only if your change makes it false.
- **Exceptions, leave untouched:** type directives, shebangs, generated-file banners, legal notices, lint suppression
  comments (only when strictly necessary, naming the rule), and the config/env files shipped to users (e.g. `.env`,
  sample configs), where comments are the documentation.

## Kotlin/Android gotchas hit in this fork

- `combine(a, b) { x, y -> … }`: after deleting one flow, a single-flow `combine(f) { … }` silently resolves to the
  vararg overload (`Array<T>`) → use the flow directly.
- `listOf(subclassA, subclassB, …)` infers `Any` (LUB) when the call sites need a common supertype — declare the
  type explicitly (`val trackers: List<Tracker> = listOf(...)`).
- `setClipToPadding` / `setClipChildren` are `ViewGroup` methods, not `View` ones (an `ImageView`/`PhotoView` has
  neither).
- ktlint `filename` rule: deleting declarations can leave a file whose name no longer matches its single
  remaining declaration → rename the file and fix the imports.

## Release process

- Bump `versionCode`/`versionName` in `app/build.gradle.kts` and add the `CHANGELOG.md` section first;
  `.github/workflows/anime_only_release.yml` ("Anime-only release") builds the APKs, writes `checksums.txt`, and
  publishes the GitHub release with the changelog section of the version being released.
- The `release` build type produces **unsigned** APKs (the signing key lives in upstream secrets), so the
  published artifacts come from the `es` build type instead: `applicationId` `com.ruuuberth.aniyomi.es`, app name
  **Aniyomi [ES]** → it installs side by side with the regular Aniyomi app. APK names:
  `app/build/outputs/apk/es/app-<abi>-es.apk`, published as `aniyomi-es-<tag>-<abi>.apk`.
- The `es` and `preview` builds are signed with a **fixed** keystore (secrets `PREVIEW_KEYSTORE_BASE64` +
  `PREVIEW_KEYSTORE_PASSWORD` / `PREVIEW_KEY_ALIAS` / `PREVIEW_KEY_PASSWORD`, exported to gradle as
  `ANIKKU_KEYSTORE_PATH` / `ANIKKU_KEYSTORE_PASSWORD` / `ANIKKU_KEY_ALIAS` / `ANIKKU_KEY_PASSWORD`).
  It is **not** in the repo: the local copy lives in `~/.config/aniyomi/preview.keystore` (password in
  `~/.config/aniyomi/credentials.txt`). Losing it means the installed builds can no longer be updated by the
  following ones. Before v0.19.2 every build used the throwaway debug keystore of the CI runner, so each
  release had a different signature and refused to update the previous one.
- Tag pushes have been unreliable here; the release workflow also fires on `release/**` branches and
  `workflow_dispatch`. All publish steps are gated on `refs/tags/` **or** `refs/heads/release/`, and the tag used
  for the release and the APK names comes from the `release_tag` step — **never** `github.ref_name` (on a branch
  that is the branch name, e.g. `release/v0.19.3`, and publishes a malformed tag). To publish: push a branch
  `release/<version>` or run `gh workflow run anime_only_release.yml --ref <ref>`, then check `gh release list`
  and delete the temporary branch.
- If a push creates no run and `gh workflow run` answers "Actions has been disabled for this repository",
  re-enable Actions in the repo's Settings → Actions (the API permissions endpoint is not enough).
- The in-app updater points at `ruuuberth/aniyomi` (`AppUpdateChecker.kt`), not upstream — keep it that way, and
  keep `GetApplicationRelease.isNewVersion` tolerant of semver tags (it must not throw on non-numeric tags).

## Dependencies

- `flexible-adapter-core` is pinned to `3268efe4`, not upstream's `c8013533`: JitPack can no longer build
  `c8013533` (404 + failed build log), which breaks resolution for every build of this repo *and* of upstream
  `aniyomiorg/aniyomi`. `3268efe4` is the previous commit of the same 2.0.0-rc line with byte-identical sources.
  Do not "restore" the old pin; if JitPack purges `3268efe4` too, the download queue UI needs vendoring.

## Data-compatibility rules (anime-only fork)

Removing features must not break existing user data or old backups:

- **Backup proto field numbers are frozen**: never renumber or reuse fields in `Backup.kt` / `LegacyBackup.kt`
  (old anime backups must still restore). `BackupOptions` keeps its 12-field shape (positional array indices are
  used by `SettingsDataScreen`).
- **Stored preference keys are frozen**: legacy keys holding real user state keep their old names even if they
  mention manga — e.g. `ENTRY_NON_COMPLETED = "manga_ongoing"`, `ENTRY_HAS_UNVIEWED = "manga_fully_read"`,
  `ENTRY_NON_VIEWED = "manga_started"`, `ENTRY_OUTSIDE_RELEASE_PERIOD = "manga_outside_release_period"`,
  `pref_remove_bookmarked`, `pref_auto_clear_chapter_cache`, `pref_auto_update_manga_sync_key`,
  `pref_mangasync_username_*`/`pref_mangasync_password_*`, notification channel
  `new_chapters_episodes_channel` (`Notifications.CHANNEL_NEW_CHAPTERS_EPISODES`), and MAL's raw URL
  `users/@me/mangalist`.
- **Trackers shipped**: myAnimeList, aniList, kitsu, shikimori, bangumi, simkl, jellyfin.
- **Anime "chapters"**: video chapters in the player (`ChapterType` in `source-api`, `ChaptersSheet`, `AniSkipApi`)
  are a legitimate anime feature — keep them.

## Agent skills

### Issue tracker

Issues and specs live as GitHub issues in `ruuuberth/aniyomi`, driven with the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

Five canonical roles: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context layout: `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.
