# Known Upstream Test Failures

These 7 test cases in `:composeApp:testAndroidHostTest` fail identically on the unmodified upstream merge-base (`4d1dbf79`) under **JDK 21.0.9** (verified in an isolated clean worktree):

1. `com.nuvio.app.features.downloads.AndroidDownloadLifecycleTest > transferStateAndCredentialsSurviveProcessRecreation[34]` (SDK 34)
   - `java.lang.AssertionError: expected:<12> but was:<0>` (`AndroidDownloadLifecycleTest.kt:56`)
2. `com.nuvio.app.features.downloads.AndroidDownloadLifecycleTest > backgroundExecutionDoesNotNeedRepositoryOrActivityCallbacks[34]` (SDK 34)
   - `java.lang.AssertionError: expected:<Completed> but was:<Paused>` (`AndroidDownloadLifecycleTest.kt:85`)
3. `com.nuvio.app.features.downloads.AndroidDownloadLifecycleTest > transferStateAndCredentialsSurviveProcessRecreation` (SDK 36)
   - `java.lang.AssertionError: expected:<12> but was:<0>` (`AndroidDownloadLifecycleTest.kt:56`)
4. `com.nuvio.app.features.downloads.AndroidDownloadLifecycleTest > backgroundExecutionDoesNotNeedRepositoryOrActivityCallbacks` (SDK 36)
   - `java.lang.AssertionError: expected:<Completed> but was:<Paused>` (`AndroidDownloadLifecycleTest.kt:85`)
5. `com.nuvio.app.features.downloads.DownloadSubtitlesTest > backgroundDownloadSavesAddonAndStreamSubtitlesBeforeVideo`
   - `java.lang.AssertionError: actual value is null` (`DownloadSubtitlesTest.kt:45`)
6. `com.nuvio.app.features.downloads.DownloadSubtitlesTest > externalPlayersReceiveReadableLocalSubtitlesWithoutAddonRequests`
   - `java.lang.AssertionError: Expected value to be true.` (`DownloadSubtitlesTest.kt:159`)
7. `com.nuvio.app.features.player.SubtitleFontImportTest > importedFontSurvivesReloadAndDuplicateImport`
   - `java.lang.IllegalStateException: Check failed.` (`SubtitleFonts.android.kt:36`, `SubtitleFontImportTest.kt:22`)

> Note: No upstream test was modified or `@Ignore`d. Any **new** failure outside this list is treated as a regression.
