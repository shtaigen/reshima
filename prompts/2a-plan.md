# Step 2a plan: Android skeleton

Prompt: `prompts/2a-skeleton.md` (its last line: "Last line of this prompt: the step is 2a, Android skeleton.").
Specification: ADR-012, ADR-013 (step 2a review; updated with this plan's findings in commit 42f416a), ADR-001, ADR-006, ADR-016, ADR-018, ADR-019; FR-01, FR-02, NFR-07, NFR-10, requirements section 6.
After approval this plan is also saved as `prompts/2a-plan.md`, like the earlier steps.

## Context
The backend is done through step 1g-4. Step 2a creates the Android app in `android/`. It is a Gradle project with one `:app` module, Hilt, Compose with Material 3 and Navigation 3. It has two placeholder screens ("My groups" and "Settings" with the language choice) and strings in English, Hebrew and Russian with RTL. It also adds `android/CLAUDE.md` and an Android CI workflow. There is no sign-in, no network and no Firebase Auth: those come in step 2b.

Decisions taken during planning are recorded in ADR-012 and ADR-013 (commit 42f416a, 2026-12-13):
- Hilt 2.61 and KSP 2.3.15. Kotlin stays 2.4.21, and the reason now given is Hilt's support for Kotlin 2.5.
- The other library versions (lifecycle, androidx.hilt, activity, appcompat, google-services, kotlinx-serialization).
- `MainActivity : AppCompatActivity`.
- `localeFilters` limited to en, iw and ru. Language names are `translatable="false"`.
- **Backup**: `android:allowBackup="false"` plus `android:dataExtractionRules` that exclude all data from cloud backup, device transfer and cross-platform transfer.
- **Launcher label**: "רשימה" in `values-iw`; "Reshima" in `values` and `values-ru`.

---

## 1. Sources ("Verify before you plan")

| # | Point | Result | Source |
|---|---|---|---|
| 1 | AGP | 9.5.3 is the latest stable. Google Maven lists `9.5.3`, then only `9.6.0-alpha01..09`. AGP 9.5 needs Gradle 9.6.0, JDK 17 and Build Tools 36.0.0, and "the maximum API level that Android Gradle plugin 9.5 supports is API level 37". | `dl.google.com/android/maven2/com/android/tools/build/gradle/maven-metadata.xml`; developer.android.com/build/releases/agp-9-5-0-release-notes |
| 1 | Gradle | 9.9.4, "Released Dec 10, 2026", marked Latest. SHA-256 of the `-bin` distribution: `b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b`. | gradle.org/releases |
| 1 | Kotlin | 2.4.21 is the latest 2.4 patch ("2.4 · June 3, 2026 · … · 2.4.21"). 2.5.0 came out 2026-12-02 and is kept out (decision above). The Compose and serialization plugins exist at 2.4.21. | kotlinlang.org/docs/releases.html; Maven Central metadata of `org.jetbrains.kotlin.plugin.compose` / `.serialization` |
| 1 | Compose BOM | 2026.12.00 is the latest. Its POM maps `ui`, `foundation`, `ui-tooling*` and `ui-test-*` to **1.13.1**, `material3` to **1.5.0** and `material-icons-core` to 1.7.8. The mapping page lists foundation 1.13.1 and material3 1.5.0 for 2026.12.00. | `dl.google.com/.../compose-bom/2026.12.00/compose-bom-2026.12.00.pom`; developer.android.com/develop/ui/compose/bom/bom-mapping |
| 1 | Hilt | Dagger/Hilt **2.61**, published 2026-12-02 (latest). 2.59.1: "Updated minimum required AGP version to 9.0.0". | Maven Central `hilt-android` metadata; github.com/google/dagger/releases |
| 1 | Navigation 3 | 1.2.2 (2026-11-18) is the latest stable. Later versions are only `1.3.0-alpha*`. | developer.android.com/jetpack/androidx/releases/navigation3; Google Maven metadata |
| 1 | Others (not pinned by the ADR) | lifecycle 2.11.1 (2026-11-18; needs AGP 9.2+); androidx.hilt 1.4.0; activity 1.13.0; appcompat 1.8.0; google-services plugin 4.6.0 (2026-11-11); kotlinx-serialization 1.13.0 ("based on Kotlin 2.4.10"); JUnit 4.13.2. | Google Maven / Maven Central metadata; the AndroidX release pages; firebase.google.com/support/release-notes/android; kotlinx.serialization v1.13.0 release |
| 2 | Kotlin version with built-in Kotlin | "Built-in Kotlin requires KGP 2.2.10 or higher and brings in KGP automatically at runtime." For AGP 9.0–9.5, KGP 2.2.10 is "both the default and minimum". When the top-level `plugins {}` block declares `org.jetbrains.kotlin.plugin.compose` at 2.2.10 or higher, "Gradle aligns KGP to that version automatically". So the root `build.gradle.kts` declares the Compose plugin at 2.4.21 (`apply false`). kapt is incompatible; migrate to KSP. `jvmTarget` defaults to `compileOptions.targetCompatibility`. | developer.android.com/build/migrate-to-built-in-kotlin |
| 2 | KSP | "Starting with KSP 2.3.0, KSP versions are no longer tied to a Kotlin version". The latest is **2.3.15**, which enforces Gradle 8.13+ and KGP 2.2.10+. 2.3.10 fixed "R-class resolution in KSP when AGP 9 built-in Kotlin is enabled". | developer.android.com/build/releases/agp-9-6-0-release-notes; github.com/google/ksp/releases; Maven Central metadata |
| 2 | Hilt with KSP and AGP 9.5 | Hilt has supported AGP 9 since 2.59 (minimum AGP 9.0.0). Hilt with KSP is documented. No page states compatibility with Kotlin 2.4 metadata, so the build proves it. If the build fails, I stop. | dagger releases 2.59, 2.59.1, 2.61 |
| 3 | ViewModel per Nav3 entry | `androidx.lifecycle:lifecycle-viewmodel-navigation3:2.11.1` provides `rememberViewModelStoreNavEntryDecorator()`, used in `NavDisplay(entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()), …)`. | developer.android.com/guide/navigation/navigation-3/save-state; lifecycle release page |
| 3 | Hilt ViewModel with Nav3 | `androidx.hilt:hilt-lifecycle-viewmodel-compose:1.4.0` provides `hiltViewModel()`. The Hilt 1.3.0 notes say these APIs "have been moved to a new artifact"; `hilt-navigation-compose` is the old path. "Use `hiltViewModel` inside the provider for that `NavEntry`." | developer.android.com/training/dependency-injection/hilt-jetpack; androidx hilt release page |
| 3 | Back stack that survives recreation | `rememberNavBackStack(Home)`: "persists across configuration changes and process death"; keys implement `NavKey` and are `@Serializable`. This matters here because a language change recreates the Activity, and the user must stay on Settings. `navigation3-runtime` already depends on `kotlinx-serialization-core`. | developer.android.com/guide/navigation/navigation-3/save-state; `navigation3-runtime-1.2.2.module` |
| 4 | `values-iw`, not `values-he` | Lint source `LocaleFolderDetector.java`: `case "he": replace = "iw";` with the message "The locale folder "he" should be called "iw" instead". The description says resources in `values-he` "will not be used, since the system will look for `values-iw`". Severity is Warning. | android.googlesource.com/platform/tools/base/+/refs/heads/mirror-goog-studio-main/lint/libs/lint-checks/src/main/java/com/android/tools/lint/checks/LocaleFolderDetector.java |
| 4 | Hebrew in the generated locale config | `GenerateLocaleConfigTask` maps each folder to `FolderConfiguration…localeQualifier`, then calls `generateLocaleString(q) = q.language + script + region` (`sdk-common/.../LocaleConfigGenerator.kt`). So `values-iw` becomes `<locale android:name="iw"/>`, the same entry as the documentation's sample (`<locale android:name="iw"/> <!-- Hebrew -->`). The report shows the generated file. | tools/base `build-system/gradle-core/.../tasks/GenerateLocaleConfigTask.kt`, `sdk-common/.../resources/LocaleConfigGenerator.kt`; developer.android.com/guide/topics/resources/app-languages |
| 4 | Locales of libraries | The task also merges the locales of dependencies, and the AGP DSL doc says AppCompat brings "all translated language strings". The plan sets `androidResources.localeFilters += listOf("en", "iw", "ru")`, so the APK and the system language list hold only our three languages (ADR-013: "the system settings list the same three languages"). | `ApplicationAndroidResources.kt` (gradle-api) KDoc; `GenerateLocaleConfigTask.kt` |
| 5 | `resources.properties` | "In the app module's `res` folder, create … `resources.properties`", then "set the default locale with the `unqualifiedResLocale` label". AGP fails with "No locale is set for unqualified res" otherwise. The file is `unqualifiedResLocale=en`. | app-languages page; `ExtractSupportedLocalesTask.kt` |
| 6 | AppCompat on API 26–32 | The manifest declares `AppLocalesMetadataHolderService` (`enabled=false`, `exported=false`, meta-data `autoStoreLocales=true`), exactly as in the documentation. Cost: "a blocking diskRead and diskWrite strictMode violation" (accepted; StrictMode is not used). On 33+ AppCompat calls `LocaleManager.setApplicationLocales`. | app-languages page; `AppCompatDelegate.java` Javadoc (androidx-main) |
| 6 | Activity base class | "If you're using Compose with `setApplicationLocales`, you must extend your activity from `AppCompatActivity`", and on Android 12 and lower the APIs "work with the AppCompatActivity context". So `MainActivity : AppCompatActivity` with a `Theme.AppCompat.DayNight.NoActionBar` window theme, and `enableEdgeToEdge()` from activity 1.13.0. | app-languages page; `AppCompatDelegate.java` |
| 7 | google-services plugin | It "converts the Firebase configuration values in the JSON file into Android string resources". The file goes in the module root (`app/`). If no client matches the package name, "the plugin throws a `No matching client found for package name` exception during the build". A missing file fails the build (`MissingGoogleServicesStrategy.ERROR`). Our file has `package_name` `io.github.shtaigen.shoppinglist`. | firebase.google.com/docs/android/google-services-plugin-and-file |
| Backup | Rules file syntax | The rules file has the form `<data-extraction-rules>` with `<cloud-backup [disableIfNoEncryptionCapabilities]>`, `<device-transfer>` and `<cross-platform-transfer platform="ios">` sections. Each holds `<include>`/`<exclude domain="file\|database\|sharedpref\|external\|root\|device_file\|device_database\|device_sharedpref\|device_root" path="…">`. The docs say: "If you specify a directory, then the rule applies to all files in the directory and recursive subdirectories"; "You can reference the current directory using `./`"; "`<exclude>` takes precedence". "If there are no rules for a particular backup mode … that mode is fully enabled", so all three sections are written. For apps targeting 31+, `allowBackup="false"` "doesn't disable device-to-device transfers" on some devices. For Android 11 and lower: "you must also specify another set of XML backup rules" (`android:fullBackupContent`). Cross-platform transfer: "The only supported value is `ios`", from Android 16 QPR2 (API 36.1). The page gives **no exclude-all idiom**. The plan excludes the directory `./` of each top-level domain (below). | developer.android.com/identity/data/autobackup |
| Backup | Lint with this setup | `ManifestDetector.checkBackup`: when `min < 31 && target >= 31` and `dataExtractionRules != null && fullBackupNode == null`, lint reports `DataExtractionRules`: "The attribute `android:dataExtractionRules` only applies for Android 12 and higher; since `minSdkVersion` is API 26 you should also set `android:fullBackupContent`". It is a Warning (Security), so with `warningsAsErrors` **the ADR setup alone fails lint**. With all three attributes set, no branch reports. `FullBackupContentDetector` (`FullBackupContent`, Fatal) validates both rules files: a `path` containing `/` is rejected only for the `sharedpref` and `database` domains, which the plan does not use, and a `<cross-platform-transfer>` needs `platform`. See open question 1. | tools/base `lint/libs/lint-checks/.../ManifestDetector.kt`, `FullBackupContentDetector.kt` (mirror-goog-studio-main); googlesamples.github.io/android-custom-lint-rules/checks/DataExtractionRules.md.html ("Severity: Warning") |
| Back | Back on the start screen | Source of navigation3-ui 1.2.2 (`navigation3-ui-android-1.2.2-sources.jar` from Google Maven): `NavDisplay` calls `require(backStack.isNotEmpty()) { "NavDisplay backstack cannot be empty" }`, so an empty back stack crashes. Its back handler is `NavigationBackHandler(isBackEnabled = sceneState.currentScene.previousEntries.isNotEmpty(), …)` (`scene/NavigationEventHandler.kt`). With only "My groups" on the stack there are no previous entries, so the handler is disabled and the system handles back: the Activity leaves. On Android 12+ a root launcher activity is moved to the background instead of being finished, and the user sees the home screen. `onBack` is not called then, but the toolbar back arrow calls it directly, so `onBack` removes an entry only when more than one is left (below). | navigation3-ui 1.2.2 sources: `ui/NavDisplay.kt`, `scene/NavigationEventHandler.kt` |
| CI | Actions | `gradle/actions/setup-gradle@v6` (v6.5.0 is the latest). Since v4 it "will perform wrapper validation on each execution". Its docs say: "Avoid using `actions/setup-java` with the `cache: gradle` option". checkout v7 and setup-java v6 are current and match `backend.yml`. The ubuntu-latest images (24.04 and 26.04; the label moved to 26.04 in Nov 2026) both ship platforms `android-37.0` and `android-36`, Build Tools 36.0.0/37.0.0, and `ANDROID_HOME`. | github.com/gradle/actions (README, docs/setup-gradle.md); actions/runner-images Ubuntu2404 and Ubuntu2604 readmes |

---

## 2. Files

The ADR changes are already committed (42f416a). This step changes no docs except `android/CLAUDE.md`.

### (a) `android/`
| File | Purpose |
|---|---|
| `settings.gradle.kts` | Repositories (google with a content filter, mavenCentral, gradlePluginPortal); `FAIL_ON_PROJECT_REPOS`; `rootProject.name = "reshima"`; `include(":app")`. |
| `build.gradle.kts` | Root: every plugin `apply false`. The Compose plugin here pins KGP 2.4.21 (source 2). |
| `gradle.properties` | `org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8`, `kotlin.code.style=official`. No `android.useAndroidX`: it defaults to true since AGP 9.0. |
| `gradle/libs.versions.toml` | All versions (section 3). |
| `gradle/wrapper/gradle-wrapper.properties`, `gradle-wrapper.jar`, `gradlew`, `gradlew.bat` | Generated by Gradle 9.9.4's own `wrapper` task (see Build). `distributionSha256Sum` is set. |
| `local.properties` | `sdk.dir=C\:\\Android\\Sdk`; ignored by git and not committed. |
| `CLAUDE.md` | Module rules (below). |
| `app/build.gradle.kts` | App module (section 3). |
| `app/lint.xml` | Lint severities with reasons (section 4). |
| `app/google-services.json` | Moved from the repository root with `Move-Item`. The root copy is untracked, so afterwards no copy is left at the root. |
| `app/src/main/AndroidManifest.xml` | `application android:name=".ReshimaApplication"`, `supportsRtl="true"`, icon, label, `Theme.Reshima`. Backup (ADR-012): `android:allowBackup="false"`, `android:dataExtractionRules="@xml/data_extraction_rules"`, `android:fullBackupContent="@xml/backup_rules"` (open question 1). `MainActivity` exported with MAIN/LAUNCHER. `AppLocalesMetadataHolderService` as in source 6. No permissions. |
| `res/xml/data_extraction_rules.xml` | Android 12+ (ADR-012 "Backup"). `<cloud-backup>`, `<device-transfer>` and `<cross-platform-transfer platform="ios">` each hold `<exclude domain="root" path="./"/>`, `<exclude domain="device_root" path="./"/>` and `<exclude domain="external" path="./"/>`. These three domains are the top-level directories: `file`, `database` and `sharedpref` lie inside `root`, and the `device_*` ones inside `device_root`. No `<include>`, so nothing is added back, and "`<exclude>` takes precedence" anyway. No `<platform-specific-params>`: it names an iOS app (bundleId, teamId), and we have none. An XML comment links ADR-012 and the docs page. |
| `res/xml/backup_rules.xml` | Android 11 and lower: `<full-backup-content>` with the same `root` and `external` excludes. `device_root` is left out; it is meaningful only with the Android 12+ format. With `allowBackup="false"` this file is inert on those versions; it exists so the DataExtractionRules lint check passes without a suppression (open question 1). |
| `app/src/main/res/resources.properties` | `unqualifiedResLocale=en`. |
| `res/values/strings.xml`, `values-iw/strings.xml`, `values-ru/strings.xml` | Strings (below). |
| `res/values/themes.xml` | `Theme.Reshima` with parent `Theme.AppCompat.DayNight.NoActionBar`: the window theme only. Compose draws with `MaterialTheme`. |
| `res/values/ic_launcher_background.xml`, `res/drawable/ic_launcher_foreground.xml`, `res/mipmap-anydpi/ic_launcher.xml` | A simple adaptive icon (vector checklist) with a monochrome layer. `mipmap-anydpi` without `-v26`, because minSdk is 26. |
| `…/shoppinglist/ReshimaApplication.kt` | `@HiltAndroidApp class ReshimaApplication : Application()`. |
| `…/shoppinglist/MainActivity.kt` | `@AndroidEntryPoint class MainActivity : AppCompatActivity()`; `enableEdgeToEdge()`; `setContent { ReshimaTheme { AppNavigation() } }`. |
| `…/ui/theme/Theme.kt` | `ReshimaTheme`: dynamic color on API 31+, otherwise the default `lightColorScheme()` / `darkColorScheme()`, following `isSystemInDarkTheme()`. |
| `…/ui/navigation/NavKeys.kt` | `@Serializable data object MyGroupsKey : NavKey`, `@Serializable data object SettingsKey : NavKey`. |
| `…/ui/navigation/BackStack.kt` | `fun MutableList<NavKey>.popUnlessRoot(): Boolean` removes the last key only if `size > 1`, and returns whether it did. Pure Kotlin, so it can be tested on the JVM. The back stack never becomes empty, which `NavDisplay` would reject with "NavDisplay backstack cannot be empty". |
| `…/ui/navigation/AppNavigation.kt` | `rememberNavBackStack(MyGroupsKey)` and `NavDisplay` with both decorators (source 3). `onBack = { backStack.popUnlessRoot() }`, and the Settings toolbar arrow uses the same call. On the start screen the system handles back, because NavDisplay disables its handler with no previous entries (source "Back"). `entryProvider { entry<MyGroupsKey> { MyGroupsScreen(hiltViewModel(), onOpenSettings = { backStack.add(SettingsKey) }) }; entry<SettingsKey> { SettingsScreen(hiltViewModel(), onBack = { backStack.popUnlessRoot() }) } }`. |
| `…/feature/groups/MyGroupsViewModel.kt` | `@HiltViewModel`, `StateFlow<MyGroupsUiState>`; `sealed interface MyGroupsUiState { data object Empty }` (loading and error states come in 2b). |
| `…/feature/groups/MyGroupsScreen.kt` | `Scaffold` + `TopAppBar` ("My groups", a Settings action icon with a content description) + the empty-state text. Padding uses the Scaffold insets. |
| `…/feature/settings/AppLanguage.kt` | `enum class AppLanguage(val tag: String) { SYSTEM(""), ENGLISH("en"), HEBREW("iw"), RUSSIAN("ru") }`. `fromLanguageTags(tags)` reads the first tag's language subtag: `"" → SYSTEM`, `en → ENGLISH`, `iw`/`he → HEBREW` (the framework may report either), `ru → RUSSIAN`, anything else → SYSTEM. Pure Kotlin, so it can be tested on the JVM. |
| `…/feature/settings/AppLocaleSettings.kt` | `interface AppLocaleSettings { fun currentTags(): String; fun apply(tags: String) }`. `AppCompatLocaleSettings @Inject constructor()` calls `AppCompatDelegate.getApplicationLocales().toLanguageTags()` and `setApplicationLocales(LocaleListCompat.forLanguageTags(tags))`. The wrapper keeps the static AppCompat API out of the ViewModel, so it can be tested on the JVM. |
| `…/feature/settings/SettingsModule.kt` | Hilt `@Module @InstallIn(SingletonComponent::class)` with `@Binds`. |
| `…/feature/settings/SettingsViewModel.kt` | `@HiltViewModel`; `StateFlow<SettingsUiState>`, where `sealed interface SettingsUiState { data class Ready(val selected: AppLanguage, val options: List<AppLanguage>) }`, read at init from `currentTags()`. `onLanguageSelected(lang)` calls `apply(lang.tag)` and then updates the state. The ViewModel lives in the entry's store and survives the Activity recreation. |
| `…/feature/settings/SettingsScreen.kt` | `TopAppBar` with a back arrow (`Icons.AutoMirrored.Filled.ArrowBack`, mirrored in RTL), an "App language" header, and a radio group (`selectableGroup`, `selectable(role = RadioButton)`). |
| `app/src/test/java/…/feature/settings/AppLanguageTest.kt`, `SettingsViewModelTest.kt`, `FakeAppLocaleSettings.kt`, `…/ui/navigation/BackStackTest.kt` | Unit tests (section 5). |

Strings (key: en / iw / ru):
- `app_name`: Reshima / רשימה / Reshima (ADR-012 "Launcher label")
- `my_groups_title`: My groups / הקבוצות שלי / Мои группы
- `my_groups_empty`: No groups yet / אין עדיין קבוצות / Пока нет групп
- `settings_title`: Settings / הגדרות / Настройки (also the content description of the settings icon)
- `action_back`: Back / חזרה / Назад
- `settings_language`: App language / שפת האפליקציה / Язык приложения
- `language_system`: System default / ברירת המחדל של המערכת / Как в системе
- `language_english` "English", `language_hebrew` "עברית", `language_russian` "Русский": only in `values`, with `translatable="false"`. Each language is shown by its own name in every UI language, the usual pattern for a language picker. `android/CLAUDE.md` records this as the only exception.

`android/CLAUDE.md` rules:
- Stack and versions: ADR-012. Languages and RTL: ADR-013.
- Every version goes in `gradle/libs.versions.toml`, never in a build file (the app's own `versionCode` and `versionName` excepted).
- Packages are `ui/theme`, `ui/navigation`, `feature/<screen>`, and `data/` from 2b. MVVM with a sealed UI state in a `StateFlow`.
- Every UI string goes in `values`, `values-iw` and `values-ru`; only language names are `translatable="false"`. Hebrew is `iw`, never `he`.
- Layouts use start/end, never left/right. Use the AutoMirrored icons for direction.
- No emulator (NFR-10).
- Build from Git Bash in `android/`: `./gradlew assembleDebug lintDebug testDebugUnitTest`, with JDK 21 in `JAVA_HOME` and `local.properties` holding `sdk.dir`.
- Lint warnings are errors; a suppression needs a reason in `lint.xml`.
- Never commit `local.properties` or a keystore. `google-services.json` lives only here (ADR-019). Never change the application id (ADR-018).

### (b) Root
- `.gitattributes`: add `gradlew text eol=lf` under "Shell scripts must keep LF". `gradlew.bat` is already covered by `*.bat`.
- `.github/workflows/android.yml` (below).
- `.gitignore`: no change needed (checks in section 7).

```yaml
name: android

on:
  push:
    paths:
      - "android/**"
      - ".github/workflows/android.yml"
  pull_request:
    paths:
      - "android/**"
      - ".github/workflows/android.yml"

permissions:
  contents: read

jobs:
  build:
    runs-on: ubuntu-latest
    defaults:
      run:
        working-directory: android
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: "21"
      # Caches Gradle and validates the wrapper JAR on every run; no setup-java "cache: gradle" (setup-gradle docs).
      - uses: gradle/actions/setup-gradle@v6
      # The Android SDK (ANDROID_HOME, platform android-37.0) is preinstalled on ubuntu-latest. No emulator (NFR-10).
      - name: Build, lint and unit tests
        run: ./gradlew assembleDebug lintDebug testDebugUnitTest
```

---

## 3. Build files as they will be written

`android/gradle/libs.versions.toml`
```toml
[versions]
# ADR-012; sources in prompts/2a-plan.md
agp = "9.5.3"
kotlin = "2.4.21"
ksp = "2.3.15"
hilt = "2.61"
androidxHilt = "1.4.0"
composeBom = "2026.12.00"
navigation3 = "1.2.2"
lifecycle = "2.11.1"
activity = "1.13.0"
appcompat = "1.8.0"
kotlinxSerialization = "1.13.0"
googleServices = "4.6.0"
junit = "4.13.2"
# SDK levels (ADR-012)
compileSdk = "37"
targetSdk = "36"
minSdk = "26"

[libraries]
androidx-appcompat = { group = "androidx.appcompat", name = "appcompat", version.ref = "appcompat" }
androidx-activity-compose = { group = "androidx.activity", name = "activity-compose", version.ref = "activity" }
androidx-compose-bom = { group = "androidx.compose", name = "compose-bom", version.ref = "composeBom" }
androidx-compose-ui = { group = "androidx.compose.ui", name = "ui" }
androidx-compose-material3 = { group = "androidx.compose.material3", name = "material3" }
androidx-compose-material-icons-core = { group = "androidx.compose.material", name = "material-icons-core" }
androidx-lifecycle-runtime-compose = { group = "androidx.lifecycle", name = "lifecycle-runtime-compose", version.ref = "lifecycle" }
androidx-lifecycle-viewmodel-navigation3 = { group = "androidx.lifecycle", name = "lifecycle-viewmodel-navigation3", version.ref = "lifecycle" }
androidx-navigation3-runtime = { group = "androidx.navigation3", name = "navigation3-runtime", version.ref = "navigation3" }
androidx-navigation3-ui = { group = "androidx.navigation3", name = "navigation3-ui", version.ref = "navigation3" }
androidx-hilt-lifecycle-viewmodel-compose = { group = "androidx.hilt", name = "hilt-lifecycle-viewmodel-compose", version.ref = "androidxHilt" }
hilt-android = { group = "com.google.dagger", name = "hilt-android", version.ref = "hilt" }
hilt-compiler = { group = "com.google.dagger", name = "hilt-compiler", version.ref = "hilt" }
kotlinx-serialization-core = { group = "org.jetbrains.kotlinx", name = "kotlinx-serialization-core", version.ref = "kotlinxSerialization" }
junit = { group = "junit", name = "junit", version.ref = "junit" }

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }
hilt = { id = "com.google.dagger.hilt.android", version.ref = "hilt" }
google-services = { id = "com.google.gms.google-services", version.ref = "googleServices" }
```

`android/build.gradle.kts`
```kotlin
// Plugin versions live in gradle/libs.versions.toml.
// The Compose compiler plugin declared here also pins the built-in Kotlin (KGP) version (ADR-012).
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.google.services) apply false
}
```

`android/app/build.gradle.kts`
```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.google.services)
}

android {
    // Application id and namespace never change (ADR-018).
    namespace = "io.github.shtaigen.shoppinglist"
    compileSdk { version = release(libs.versions.compileSdk.get().toInt()) }

    defaultConfig {
        applicationId = "io.github.shtaigen.shoppinglist"
        minSdk { version = release(libs.versions.minSdk.get().toInt()) }
        targetSdk { version = release(libs.versions.targetSdk.get().toInt()) }
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        // ADR-013: the locale config lists exactly our three languages; library translations are dropped.
        generateLocaleConfig = true
        localeFilters += listOf("en", "iw", "ru")
    }

    lint {
        warningsAsErrors = true
        abortOnError = true
        lintConfig = file("lint.xml")
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.kotlinx.serialization.core)

    testImplementation(libs.junit)
}
```
Notes:
- SDK levels use the AGP 9 block form (`compileSdk { version = release(…) }`), as in the AGP 9.0 release notes, because `compileSdkVersion(Int)` is deprecated for AGP 10. If AGP 9.5 rejects the block form for `minSdk`/`targetSdk`, I fall back to the `Int` properties and record it in the report.
- Java 17 is chosen explicitly: AGP 9 requires JDK 17, and the Kotlin `jvmTarget` follows it (source 2).
- No previews or ui-tooling, no coroutines-test and no Turbine yet: nothing uses them in 2a. They come with the first test or screen that needs them (2b).

---

## 4. Lint
- `warningsAsErrors = true`: every warning fails `lintDebug` and so fails CI, unless `lint.xml` names it with a reason.
- Already errors by default (lint issue docs, googlesamples.github.io/android-custom-lint-rules):
  - `MissingTranslation` is "Severity : Error". It covers the requirement that every key exists in `values-iw` and `values-ru`, so no custom test is written.
  - `ExtraTranslation` is Fatal.
- Expected on a fresh build, and set to `informational` in `app/lint.xml`, each with an XML comment giving the reason:
  - `OldTargetApi`: targetSdk 36 < 37 is deliberate (ADR-012, revisit in Phase 4).
  - `GradleDependency`, `AndroidGradlePluginVersion`, `NewerVersionAvailable`: versions are chosen in ADR-012 at each step. A new upstream release must not turn CI red overnight.
- `LocaleFolder` stays a warning, which `warningsAsErrors` turns into an error, so a `values-he` folder would fail the build.
- `DataExtractionRules` (Warning, Security) is not suppressed. With `allowBackup="false"`, `dataExtractionRules` **and** `fullBackupContent` all set, none of the `min < 31` branches in `ManifestDetector.checkBackup` reports (source "Backup"). `FullBackupContent` (Fatal) validates both XML files. The report shows that neither appears.
- RTL checks (`RtlHardcoded` and the others) apply to XML layouts. There are none; Compose uses start/end by design.
- Any other warning on the first build is fixed in the code. If a fix needs a decision not covered by an ADR, I stop and ask; I do not suppress it silently. The report lists the warnings of the first run and what was done with each.

## 5. Tests (JVM, `testDebugUnitTest`)
- `AppLanguageTest` (ADR-013, NFR-07):
  - The tags passed to AppCompat: System default → `""` (an empty locale list), English → `en`, עברית → `iw`, Русский → `ru`.
  - Read back: `""` → SYSTEM; `iw`, `he` and `iw-IL` → HEBREW; `ru-RU` → RUSSIAN; `en` → ENGLISH; an unknown tag → SYSTEM.
  - Test names start with `ADR-013`.
- `SettingsViewModelTest` (ADR-013), with `FakeAppLocaleSettings`:
  - The initial state reflects the stored tags (`"iw"` → selected HEBREW; `""` → SYSTEM).
  - Selecting Русский applies `"ru"` and updates the state.
  - Selecting System default applies `""`.
  - The options are exactly SYSTEM, ENGLISH, HEBREW, RUSSIAN, in that order.
- `BackStackTest` (ADR-012 navigation), on a plain `mutableListOf<NavKey>`:
  - `[MyGroups, Settings]` → `popUnlessRoot()` returns true and leaves `[MyGroups]`.
  - `[MyGroups]` → returns false and leaves `[MyGroups]`; called twice, the list is still not empty.
- Missing translations: lint `MissingTranslation` (section 4).
- No mutation checks (ADR-016).

## 6. Build on this machine (Git Bash)
1. Download `gradle-9.9.4-bin.zip` into the scratchpad and check its SHA-256 against the value from gradle.org. Then, in `android/` (with `settings.gradle.kts` present), run `<scratchpad>/gradle-9.9.4/bin/gradle wrapper --gradle-version 9.9.4 --distribution-type bin --gradle-distribution-sha256-sum b2e94884…9f9b`.
2. `JAVA_HOME=/c/jdks/temurin-21`. `android/local.properties` holds `sdk.dir`. The SDK has `platforms/android-37.0` and build-tools `36.0.0`.
3. From `android/`: `./gradlew assembleDebug lintDebug testDebugUnitTest`.
4. `./gradlew buildEnvironment` shows KGP resolved to 2.4.21.
5. Show the generated locale config (`app/build/…/xml/_generated_res_locale_config.xml`): it lists `en`, `iw` and `ru`, and has `android:defaultLocale="en"` (compileSdk ≥ 35).
6. No emulator. The developer installs from Android Studio.

## 7. Git checks (run after the files exist; outputs go in the report)
- `git check-ignore -v -n --no-index`, already run during planning:
  - `android/app/google-services.json` is **not** ignored (matched by `!android/app/google-services.json`).
  - `google-services.json` and `android/google-services.json` are ignored (line 14).
  - `android/local.properties` is ignored (line 12).
  - `android/.gradle/`, `android/app/build/` and `android/build/` are ignored (lines 32–33).
  - `android/gradle/wrapper/gradle-wrapper.jar` and `android/gradlew` are **not** ignored (`::`).
  - These are repeated in the report.
- `git check-attr text eol -- android/gradlew android/gradlew.bat` should give `eol: lf` and `eol: crlf`.
- After `git add` by the developer, `git ls-files --eol android/gradlew android/gradlew.bat` should give `i/lf … attr/text eol=lf` for `gradlew`. Before staging, the report shows `git add --dry-run` and `check-attr`; I do not stage files myself.
- The report tells the developer to run `git add --chmod=+x android/gradlew` (Windows does not keep the executable bit).
- `Test-Path google-services.json` at the root is False after the move.

## 8. Manual check (Galaxy A35, Android 14; real device, NFR-10)
1. Install from Android Studio over USB (Run 'app'). Expected: the app opens on "My groups" with the text "No groups yet" and a settings icon at the top end. Content is not hidden under the status or navigation bars.
2. Tap the settings icon. Expected: "Settings" opens with a back arrow at the start, the header "App language", and four options; "System default" is selected.
3. Press the back arrow, then open Settings again and use the system back gesture. Expected: both return to "My groups".
3a. On "My groups", use the system back gesture (or button). Expected: the app closes and the home screen shows; there is no crash and no blank screen. Open the app again from the launcher: "My groups" shows. Android 14 keeps the root activity in the background instead of finishing it, so the app may resume without a splash; either way it is "My groups".
4. Select "עברית". Expected: the screen redraws in Hebrew and stays on Settings. The title "הגדרות" and the text are right-aligned, the back arrow is on the right and points right, the radio buttons are on the right of their labels, and "עברית" is selected.
5. Press back. Expected: "הקבוצות שלי" with the settings icon on the left (end in RTL).
6. Close the app (swipe it away in Recents) and open it again. Expected: still in Hebrew.
6a. With the phone in English, look at the launcher label. Expected: "Reshima". The launcher follows the system language, not the in-app one (ADR-012 "Launcher label").
7. Open the phone's Settings → Apps → Reshima → Language. Expected: exactly System default, English, עברית and Русский, with Hebrew selected.
8. In the app, select "Русский". Expected: Russian texts ("Настройки", "Язык приложения", "Как в системе"), laid out left to right.
9. Select "English". Expected: English texts.
10. Select "System default" (with the phone in English). Expected: the app follows the phone language, and the radio shows "System default". Restart the app; it shows the same.

## 9. Open questions: both decided in ADR-012 "Backup" (docs commit after 42f416a). The proposals below are accepted.
1. **`android:fullBackupContent` in addition to ADR-012 "Backup".** ADR-012 names `allowBackup="false"` and `dataExtractionRules`. With minSdk 26 and target 36, lint reports `DataExtractionRules` for exactly that pair ("you should also set `android:fullBackupContent`"), and with `warningsAsErrors` this fails CI. The backup docs also say devices on Android 11 and lower need "another set of XML backup rules".
   - **Proposal:** add `android:fullBackupContent="@xml/backup_rules"`, which excludes everything (inert on Android 11 and lower, because `allowBackup="false"` already disables backup there). Record it in ADR-012 with a one-line docs commit before the code commit.
   - Alternative: no `fullBackupContent`; set `DataExtractionRules` to `ignore` in `lint.xml` with the reason "allowBackup=false covers Android ≤ 11".
2. **Exclude-all syntax.** The docs give no exclude-all idiom. The plan excludes `./` in `root`, `device_root` and `external`, based on the documented rules ("applies to all files in the directory and recursive subdirectories", "current directory using `./`"). Device transfer cannot be tested without a second phone, so the proof is the documentation plus lint `FullBackupContent`. Approving the plan accepts this.

## 10. Report
`prompts/2a-report.md` contains:
- what was created and the sources (this table);
- the build output summary (tasks, test counts, lint result and the warnings of the first run);
- the generated locale config;
- the KGP version from `buildEnvironment`;
- the git checks with their output;
- differences from the plan;
- the manual check steps;
- the `git add --chmod=+x android/gradlew` reminder.

Suggested commit (the developer commits; the ADR changes are already committed, including both open questions in ADR-012 "Backup"):
- `feat(android): add the app skeleton with Hilt, Navigation 3 and three languages (step 2a)`

No commit or push by me.
