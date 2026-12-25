# Ilay for Reddit

Parts of the built-in Reddit feed are adapted from **Ilay for Reddit** by
Benny Barak.

- Upstream: https://github.com/bennybar/LuliReddit
- License: MIT (unmodified upstream license in [LICENSE](LICENSE))
- Retrieved: 2026-12-25

## Adapted code

The following Grace Launcher Kotlin files adapt logic and structures from Ilay
for Reddit; the shape of the original is preserved in the comments of each
file:

- `app/src/main/java/com/galaxyrio/gracelauncher/platform/RedditClient.kt`:
  website-session transport, `token_v2` renewal, app GraphQL persisted
  operations (`HomeFeedSdui`, `PostsByIds`) and `gqlPostData`.
- `app/src/main/java/com/galaxyrio/gracelauncher/platform/RedditSession.kt`:
  session store model.
- `app/src/main/java/com/galaxyrio/gracelauncher/ui/home/RedditLogin.kt`:
  sign-in WebView flow and cookie capture.
- `app/src/main/java/com/galaxyrio/gracelauncher/ui/home/RedditFeedPage.kt`:
  30-minute keep and catch-up paging.
- `app/src/main/java/com/galaxyrio/gracelauncher/ui/home/RedditPostPopup.kt`:
  two-stage comment loading and threaded-comment rails.
- `app/src/main/java/com/galaxyrio/gracelauncher/ui/home/RedditMarkdown.kt`:
  inline markdown model and snippet renderer.

The full license is included in the APK at
`res/raw/settings_ilay_license.txt` (kept by `res/raw/keep.xml`).
