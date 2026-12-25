# Ghi chú GraceLauncher

Nhật ký các vấn đề đã chẩn đoán và việc đã làm trong repo này, mới nhất ở trên.
Mỗi mục ghi rõ **bối cảnh → nguyên nhân/cách xử lý → verify**.

---

## 2026-12-25 — Chuyển memory của GraceLauncher từ home vào repo

**Bối cảnh**: AGENTS.md đổi quy ước sang memory riêng từng repo/folder; user yêu cầu chuyển hết memory vào repo, không lưu ở home.

**Đã làm**:
- Tạo `NOTES.md` ở gốc GraceLauncher và chuyển 3 mục GraceLauncher từ `~/.config/opencode/memory/NOTES.md` vào đây (review/license/merge hôm nay, feed fixes 20:48, feed Discover 24/12).
- Xoá 3 mục đó khỏi `~/.config/opencode/memory/NOTES.md`; các ghi chú hệ thống/Omarchy/Hyprland/Dock vẫn để ở global vì không thuộc repo này.
- Thêm mục `## Memory` vào `AGENTS.md`: ghi tóm tắt vào `NOTES.md` của repo (mới nhất ở trên), không ghi vào `~/.config/opencode/memory/`.

---

## 2026-12-25 — GraceLauncher: review commit tuần + bổ sung license Ilay + merge upstream

**Bối cảnh**: user yêu cầu review các commit và uncommitted changes vài ngày gần đây của repo `/mnt/Hai/Work/GraceLauncher` (chỉ commit của user "Hai Lee"). Tuần đó có `afb2c38` (feed built-in Discover + Reddit), `2e93ae2` (swipe back feed→HOME), `1b53f57` (fix HOME từ app khác + Mark as read — user đã tự commit đống uncommitted trước khi thực hiện). Working tree sạch.

**Kết quả review**: không có bug blocking; keystore/`keystore.properties` đã gitignore & không tracked; migration 37→38 + schema 38.json + backup rules `reddit_session.xml` + cookie/Reddit session (network IO, timeouts, renew token mutex, không log cookie) + WebView hardening + AIDL binder→main + ExoPlayer release + pager index shift qua `HomePages` + resources/plurals đều ổn. Gap: (1) chưa test trên thiết bị thật (không có máy cắm); (2) thiếu license MIT của Ilay for Reddit dù code adapted; (3) fork tụt sau upstream; (4) `Log.d` vào release do thiếu proguard rules; (5) release version/CHANGELOG chưa bump (chưa release).

**Đã thực hiện**:
- Thêm `third_party/ilay-reddit/LICENSE` (MIT © 2026 Benny Barak, lấy từ `github.com/bennybar/LuliReddit`) + `NOTICE.md` liệt kê 6 file Kotlin adapted; thêm bản text trong APK `app/src/main/res/raw/settings_ilay_license.txt` và đưa vào `res/raw/keep.xml` (giống material-symbols). Commit `ddfc579`.
- Merge `upstream/master` (13 commits mới, tới `4ca7c57 支持调整高度和锁定`/`a05a76e`/`cd1bea7 tablet 布局优化`/l10n) ⇒ commit merge `f6c2ddc`. Conflict ở `LauncherScreen.kt` (10 chỗ) và `SettingsDirectory.kt`:
  - `SettingsDirectory.kt`: gộp `FeedGraceButton` + `NotificationFonts, NotificationColors` + `MediaPlayerPresets, MediaPlayerColors`.
  - `LauncherScreen.kt`: upstream thay `editingHome`/`widgetEditRequest`/`moveWidget` bằng `heightTarget: HeightTarget?` + `heightEditRequests: Flow<HeightTarget>` + `adjustHeight` (`editingHeight`/`editingHome`/`editingAppList`/`editingWidgetHeight`). Giữ logic feed của mình: `feedPageEnabled`, `HomePages`, `previousPages` index tracking, `pagerScrollEnabled` (feed/widget swipe + `!editingHeight`), `returnHome(fromHomeIntent)` + `redditPopupPost`, effective GraceButton cho feed; lấy sang `editingLayout = editingWidgetHeight`, `pages.widgetIndex` thay index 1, `heightTarget = null` thay `editingHome = false`, `onFinishEditing = ::finishHeightEdit`, bỏ `LaunchedEffect(widgetEditRequest)`.
  - `MainActivity.kt` auto-merge ổn: giữ `wasStopped`/`closePopupToFeed`; upstream thay `widgetEditRequest` bằng `Channel<HeightTarget>` + `handleHeightRequest` (vẫn tương thích `EXTRA_EDIT_WIDGET` → `HeightTarget.Home`).
- Verify: `scripts/docker-gradle.sh :app:testDebugUnitTest` BUILD SUCCESSFUL 1m48; `:app:compileDebugAndroidTestKotlin` BUILD SUCCESSFUL 43s. Chưa chạy connected tests vì `adb devices` trống.
- Đã push lên `origin` (fork `hailee0710/GraceLauncher`): `1b53f57..f6c2ddc`.
- Chưa làm (chờ user): thêm proguard rule để strip `Log.d` release; bump versionCode/CHANGELOG khi release; chạy connected tests khi có máy.

---

## 2026-12-25 — GraceLauncher feed fixes + release build 20:48

**Yêu cầu**: (1) từ app khác về home không được thấy feed page (flash hay dừng lại ở feed); (2) từ feed bấm Home phải về homescreen; (3) post Reddit có nút Mark as read; (4) popup post khi bấm Home (launcher đang foreground) đóng popup về lại feed page.

**Đã làm** (`/mnt/Hai/Work/GraceLauncher`, build Docker `scripts/docker-gradle.sh`):
- `ui/ScreenPositionEffect.kt`: trước đây chỉ set `pendingReturn` trong ON_STOP rồi `returnHome()` trong LaunchedEffect sau resume → frame feed hiện trước khi reset. Nay ghi nhận `awayByStop` trong ON_STOP; ở **ON_RESUME gọi `returnHome()` đồng bộ ngay trong lifecycle callback** (nếu `rememberScreenPosition == false` và không preserve) trước frame vẽ đầu tiên ⇒ về thẳng homescreen. `pendingReturn` vẫn giữ cho case settings chưa load/remember=true. Test `ScreenPositionEffectTest` đã sửa đúng semantics (reset lúc resume). Lưu ý: `rememberScreenPosition=true` vẫn cố tình giữ màn cũ theo setting (trừ khi HOME intent từ app khác).
- `MainActivity.kt`: thêm cờ `wasStopped` (true từ `onStop`, clear ở `onPostResume`), `onNewIntent` HOME truyền `closePopupToFeed = !wasStopped && RESUMED`. Từ app khác (kể cả đang mở popup) → luôn full reset HOME; bấm Home lúc launcher foreground + popup đang mở → chỉ đóng popup về feed.
- `LauncherViewModel.kt`: `returnHomeRequests` đổi `Flow<Unit>` → `Flow<Boolean>` (`requestReturnHome(closePopupToFeed = false)`).
- `ui/LauncherScreen.kt`: `returnHome(fromHomeIntent)` — nếu `fromHomeIntent && redditPopupPost != null` thì chỉ `redditPopupPost = null` (về feed); còn lại reset full + `homePager.requestScrollToPage(pages.homeIndex)` (không dùng `scrollToPage` suspend để chạy được đồng bộ). `redditPopupPost` state được hoist lên `LauncherScreen`, truyền xuống `FeedPage`/`RedditFeedPage`; tự clear khi rời feed/đổi source.
- `ui/home/RedditFeedPage.kt` + `res/values/strings.xml`: thêm nút `✓ Mark as read` (`reddit_mark_read_<id>`) mỗi post card, gọi `RedditReadStore.markRead(post.id)`, hoạt động với Show/Gray out/Hide; đã read → `✓ Read` disabled. Thêm chuỗi `feed_reddit_mark_read`, `feed_reddit_marked_read`.
- Lưu ý lần sửa đầu 19:19: chỉ reset trong ON_STOP + `closePopupToFeed` dựa `lifecycle.currentState` vẫn có thể kẹt feed (popup đang mở / trạng thái lifecycle lúc onNewIntent) → đã thay bằng cơ chế `wasStopped` + reset đồng bộ ON_RESUME.

**Verify**: `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, `:app:assembleDebug`, `:app:assembleRelease` đều BUILD SUCCESSFUL (R8 + lintVital). Chưa có thiết bị Android kết nối nên chưa test live.
- APK release cuối: `app/build/outputs/apk/release/app-release.apk` — SHA-256 `0457410954529607040b95baa9a1bb0f85e513c6e1a35bd7bc5d3cb0965180fe` (ký bằng keystore cố định `release.jks`, cert SHA-256 `01963624…822b68`, DN `CN=Test Release, OU=Grace, O=Local, L=Test, ST=Test, C=VN`).
- Lưu ý: nếu máy bật setting **"Remember screen position"** (`rememberScreenPosition=true`) thì trở về từ app bằng recents/back (không phải HOME intent) vẫn giữ màn cũ theo thiết kế; HOME intent từ app khác đã buộc về home.

---

## 2026-12-24 — GraceLauncher: feed Discover — native overlay chạy trên Sony, web feed không có Discover ở VN, đã bỏ Google News

**Bối cảnh**: repo `/mnt/Hai/Work/GraceLauncher` (Android launcher, build qua Docker `scripts/docker-gradle.sh`). Đã làm tính năng trang feed bên trái Home (vuốt từ mép trái sang phải) + action `GraceButtonAction.Feed` + trang cài đặt Feed. Chưa commit các thay đổi này.

**Đã làm / đã kiểm chứng**

- **Native overlay (Launcher3 protocol)**: thêm AIDL `com.google.android.libraries.launcherclient.ILauncherOverlay(Note: descriptor phải khớp Google app)`, `platform/FeedOverlayClient` (bind service `WINDOW_OVERLAY`, `windowAttached2`, relay `onScroll`), cột `feedJson` + migration DB 37→38 (`38.json` đã sinh), backup chấp nhận `databaseVersion` cũ hơn (test trên máy 5/5 pass).
- **Trên Sony 701SO (Android 9, Google app cũ 17.6.59)**: Discover gốc nhúng trong Grace chạy thật (vuốt vào, Back đóng đúng). Đã sửa kèm 1 lỗi có sẵn của upstream: `RussianRomanization.kt` dùng regex `\p{IsCyrillic}` làm crash trên Android 9 → đổi sang dải Unicode tường minh. Cũng sửa `Dockerfile` thêm `chmod -R a+rX` cho SDK (binary `aidl` 0744 không chạy được với host uid).
- **Ký release cố định**: `release.jks` + `keystore.properties` ở gốc repo (đã gitignore, alias `grace`, pass `gracepass`, SHA-256 `01963624…48822b68`), `signingConfigs` đọc file nếu có, không có thì build unsigned như cũ. APK: `app/build/outputs/apk/release/app-release.apk`. Đã chứng minh bằng thí nghiệm: khác key → `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; cùng key → cài đè được. **Không lấy được private key của upstream từ APK** (release GitHub ký `CN=Mingrui Huang`).
- **Web feed built-in (user đã duyệt thêm quyền `INTERNET`)**: `FeedSource` Automatic/GoogleApp/Web. Automatic dùng native khi provider gắn được, latch sang web khi provider không báo attached sau grace period. WebView tải `google.com/?gl=nz&hl=<lang máy>&cs=…`, đăng nhập trong feed, nút xóa cookie trong Settings. Reload đúng 2 trigger user chốt: **kéo xuống** và **vuốt qua trang feed** (mỗi lần settled vào feed +1; đang ở trang login/preferences thì không reload để khỏi ngắt luồng đăng nhập). Build + unit test + `FeedSettingsTest` trên máy (5/5) đạt. Lưu ý `lintDebug` vẫn đỏ vì 8 lỗi cũ không liên quan.

**Triệu chứng → nguyên nhân (trang web feed chỉ ra Search/Trending, không có feed)**

- Sau khi user đăng nhập trong WebView, nút Sign in biến mất (session có hiệu lực) nhưng trang chỉ hiện "Trending searches", cuộn xuống hết trang cũng không có thẻ.
- Đã thử trên chính máy Sony (Chrome cùng tài khoản): `?gl=nz`, `google.co.nz`, `?client=ms-android-google`, đổi Results region sang New Zealand trong Search settings — tất cả vẫn chỉ Trending. Trong Other settings **không có** công tắc "Show Discover on home page".
- Chrome New Tab (cùng máy/tài khoản) **có** Discover thật (thẻ VnExpress tiếng Việt) → tài khoản lấy được feed, nhưng qua API native riêng của Chrome (`discover-pa.googleapis.com`, gRPC streaming `google.internal.discover.discofeed…`), không có trang HTML để WebView tải. Mobile google.com từ ~10/2026 cũng chỉ trả Trending (khớp báo cáo của Cotlet/Lawnchair).
- Kết luận: với tài khoản/khu vực VN, **Discover trên web không tồn tại** ở các đường dẫn thử được. Feed gốc trên Android 16/Google app mới (17.83+) bị Google chặn với launcher thứ ba (chỉ chấp nhận app hệ thống hoặc OS userdebug/eng); Lawnchair/Nova/Smart/Hyperion đều hỏng từ 12/2026.

**Quyết định cuối (theo yêu cầu user)**

- **Bỏ hẳn fallback Google News** (user không muốn News, chỉ muốn feed): đã xoá code + asset `feed_news.js`, grep không còn `news.google.com`. Khi không có thẻ Discover, Grace hiện thẻ "Discover did not appear for this account or region…" + Retry đè lên trang Trending.
- Đã hoàn lại Results region trong Chrome của user về "Current Region" (đã thử nghiệm đổi sang NZ).

**Việc còn mở / cách lấy feed thật trên Android 16 nếu user đổi ý** (đều là thứ user đã loại trừ lúc đầu): companion dùng Shizuku, Google app ReVanced + microG/GmsCore (`gdiscover-revanced`), root cài bridge làm system app, hoặc hạ cấp Google app xuống < 17.83 (tạm thời, Play sẽ cập nhật lại). Viết client cho API gRPC của Chrome NTP được đánh giá là dự án dịch ngược lớn, dễ vỡ — không khuyến nghị.

**Lưu ý vận hành**: build debug trong Docker dùng debug keystore sinh lại mỗi container nên cài đè debug↔release phải gỡ trước; connected test cũng vậy (`uninstallIncompatibleApks=false`). Máy test Sony hay rớt USB (Device 005 biến mất khỏi bus) — cắm lại là adb thấy lại.
