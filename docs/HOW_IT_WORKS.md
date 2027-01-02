# How FeurStagram works

This page is for contributors and for anyone who wants to check what the patches change.
For installing and using the app, see the [README](../Readme.md) and the [installation guide](INSTALL.md).
To build the APK yourself, see [Build from source](BUILD_FROM_SOURCE.md).

Patches locate their injection points by **fingerprint** (matching code by
stable traits like class names, strings and method shapes) rather than by
obfuscated names, so they keep applying across Instagram updates. The runtime
logic lives in compiled extension classes that are merged into the app.

## Settings hook
A fingerprint matches the main tab-bar binder and injects a watcher on it. The
watcher adds a FeurStagram button to the header of the user's own profile (the
one with the "Create" button on its left), just before the menu button, and puts
it back on any layout pass where Instagram rebuilt the header; it carries the red
update dot. It also resolves the
tab ids by name (`Ids`, over `Resources.getIdentifier(...)`), grabs the Home tab (or the first
visible tab when Home is hidden) once laid out, and installs a long-press
listener. Either one
opens a full-screen Material dark page: content toggles plus a landing-page
selector, all backed by `SharedPreferences` (`feurstagram_prefs`). The same
hook installs the navigation-tab/Notes/Instants hiders, the hidden-tab swipe
skipper and the cold-start landing-page redirect.

## Quoicouview mode
When Quoicouview is enabled or Notes are blocked, the Direct inbox uses Instagram's
view-based list renderer, including on accounts assigned the fully Compose inbox.
The renderer choice is applied both to view setup and data delivery.
The list uses an `IgRecyclerViewAdapter`: a list of models, each drawn by
the row type registered for its class. The patch registers one more row type,
`StoriesTrayRow`, in every such adapter (it is made a subclass of Instagram's
obfuscated row and holder base classes at patch time), and hooks the adapter's
list updates so the inbox's list gets the stories row right after its search
bar (the search bar's obfuscated list models are found at patch time). The row holds the
feed's own stories tray: Instagram keeps every tab's page alive, so the feed
keeps the tray up to date while it is drawn in the inbox. A tap opens the story
exactly as on Home, growing out of the avatar and shrinking back into it on
close: the feed tray controller's "is the feed visible" checks accept the tray
in the inbox, and the controller, a lifecycle listener of the feed fragment,
follows the inbox's resume and pause instead, together with its data controller.
Returning to Messages runs Instagram's client-side story sort, and pulling to
refresh also requests new stories. The viewer is added over the
inbox rather than replacing it, so closing it does not wait for the inbox to be
rebuilt. The feed header's notifications
button is moved to the inbox header the same way. The story camera is the swipe
navigation's panel left of the tab pages, which Instagram only turns on, and only
lets a swipe from the main page reach, while Home is the current tab: both "is
Home current" checks of the tab controller accept Messages, and the tab pager
tells the swipe navigation it cannot scroll onto the hidden pages left of
Messages, so the tray's "Your story" (+) and a swipe to the right open the camera. A third patch keeps the hidden
Home out of the tab Back history. Instagram has several main layouts, picked per
account and sometimes per launch: the mode answers the override they all read
first, so it always gets the one with a tab pager and a Messages tab. The pager's
pages load when first shown, so the feed's page is told to load right away, for
launches that do not start on Home.

## Content response filtering
Instagram sends requests through its own Tigon transport, with its own authentication,
parameters, scheduling and retries. FeurStagram no longer throws a network error to
hide a surface. After a successful response arrives, an incremental JSON filter
empties the root content lists for surfaces the user blocked, retaining metadata and
security messages. Pagination flags for an emptied surface are disabled locally to
avoid repeated automatic load-more requests. The full response still crosses the
network; it is not displayed, and media URLs removed from the response are not fetched
just to imitate a view.

The filter handles UTF-8, nested objects, escaped strings and arbitrary transport
chunk boundaries without buffering a full response. Non-success HTTP responses pass
through unchanged. Parse hooks also suppress home feed units and story-tray entries.

## Telemetry blocking
With **Block telemetry** on (the default, *Privacy* page of the settings),
Instagram's analytics events are dropped where they would enter its queue on disk
(`app_analytics/`), and what an earlier version left in that queue is deleted before
it is opened. Cancelling the uploads alone is not enough: the events then pile up,
and Instagram reads the growing queue again and again in the background. The
requests that upload Instagram's usage analytics are cancelled as they start, the
way a network failure would: the Pigeon/Falco event batches (`/pigeon_nest`,
`/logging_client_events` on graph.instagram.com and graph.facebook.com), the
experiment-exposure log (`/launcher/mobileconfiglogging/`), activity-feed impression
logs (`/news/log/`) and Meta's ad-measurement pixel loaded into the in-app browser
(`/fbevents.js`). Nothing else is cancelled: sign-in, two-factor, integrity and
security checks, configuration, uploads, messages and every content request keep
Instagram's native behaviour, and read receipts and story views are left to the
ghost-mode options. The toggle is independent of **Ads** and is not frozen by the
permanent lock. Turning it off restores Instagram's own telemetry.

FeurStagram adds no synthetic views, interactions, heartbeat requests or background
polling. This does not establish why an account was restricted, and does not
guarantee protection from restrictions.

## External links
With **Open links outside Instagram** on (off by default, *Privacy* page of the
settings), a tapped link never reaches the in-app browser. Links share one launcher
method, matched by its log tag and tracking strings; the patch hands its URL to an
extension helper first. The helper unwraps Meta's click-tracking redirect
(`l.instagram.com/?u=…`) and sends the real address to Android as a normal view
intent, so the app registered for it or the default browser opens. Instagram is then
told `EXTERNAL_BROWSER`, its own result for that case. Three things keep the in-app
browser: Instagram's own pages (help, security checks, Accounts Center), launches whose
caller waits for a result (a checkout), and links no installed app can open.

## Feed item filtering
Endpoint selection alone cannot separate ads and "suggested" units that Instagram injects
**inline** into the Home Feed payload — they arrive inside the normal
`/feed/timeline/` response, not on a separate URL. A second fingerprint matches
the feed-item JSON deserialiser (by the stable wire-format type tokens like
`clips_netego` and the `parseFromJson` method name) and rewrites a blocked
unit's type token to an invalid one. Instagram's own parser then routes it to
its "unknown FeedItem type" branch and drops it — no crash. Ad/promo units are
gated on the **Ads** toggle, suggested/netego units on the **Suggested
accounts** toggle.

## Following feed only
A fingerprint matches the main-feed request class (by its debug-string shape)
and rewrites the request's `pagination_source` header from the recommended feed
to `following`, so the Home Feed returns only accounts you follow. The header
field is obfuscated, so it is resolved dynamically each build rather than
hardcoded. Gated on the **Following feed only** toggle.

## Deep-link signature bypass
Instagram checks that the running APK is signed by Meta before it follows a deep
link into its own content. A re-signed FeurStagram build fails that check, so
shared links (posts, reels, profiles) silently dropped to the home feed. A patch
adds FeurStagram's own signing key to Instagram's two signing-certificate trust
checks, so it treats the build as genuine and deep links resolve normally. Every
other app keeps Instagram's answer: trusting every key made the Android share
sheet look like a Meta app, which Instagram's "share externally" scope removes
(#182). It matches on a stable
error string rather than obfuscated names, so it needs no per-version
maintenance. Fixes #36 and #106.

## Grayscale
Each window of the app (activities, dialogs, sheets, popups) is drawn into a
hardware layer whose paint holds a zero-saturation colour matrix; new windows are
caught as Android's window manager records them. Instagram's video player normally
renders on a `SurfaceView`, whose pixels never pass through the window, so while
Grayscale is on the player is sent down its own "enforce texture view" path
(`getEnforceTextureView`, an unobfuscated name), which the filter covers. The camera
preview and live video stay on a `SurfaceView` and keep their colours. Measured on a
Pixel over six Reels swipes: frame time p50 5 → 7 ms, p90 10 → 15 ms, janky frames
3.8 % → 4.1 %.

## Force SDR display
Instagram switches its window into HDR mode at runtime (server-gated per
account), which lifts the black floor on HDR OLED panels and leaves the flat dark
UI looking washed out for no benefit. A patch reroutes every window colour-mode
change through an extension helper that pins the window to SDR when the **Force
dark** toggle is on (default), keeping blacks deep; turning it off passes
Instagram's original colour mode through untouched. It hooks the framework
`Window.setColorMode` call, so it too needs no per-version maintenance.

## Suggested accounts in the story tray

Suggested accounts mixed into the story tray are not a separate request: they arrive as
entries of the tray response itself, with a `reel_type` of their own
(`suggested_user`, `suggested_creator_reel`, …). A parse-layer hook drops
them when *Suggested accounts* is blocked, the same way feed ads are filtered.
`/discover/surface_with_su/` is deliberately left alone: the same response carries a
profile's mutual followers, and the "Mutual" tab of its follower lists never loads once
the suggestions in it are emptied.

## Reels in search results

Search and hashtag pages are fetched over GraphQL by Instagram's native transport, so
their responses never cross the response filter. Every reader of such a page's media
goes through one getter of the response model; with *Reels* blocked, the media whose
`product_type` is `clips` are left out of what it returns.

## Server-sent promotions

Instagram's server sends "quick promotions" with any page: full-screen pages, sheets,
cards in the feed, tooltips. They come back whatever was answered before. The list is
filtered before Instagram picks from it: with *Instagram popups* hidden, the "set up on
a new device" pages (surface 11483) and the other promotions asking for the contacts or
the location go while Android denies that access, and with
*AI* hidden, the ones for Meta's AI. The rest is left alone, since the same channel can
carry screens that matter to the account.

## Content response paths

These requests remain enabled; their responses are filtered.

| Path / pattern | Purpose | Toggleable |
|----------------|---------|------------|
| `/feed/timeline/` | Home feed posts | Yes |
| `/feed/reels_tray` | Stories tray | Yes |
| `/discover/topical_explore` | Explore tab content | Yes |
| `/clips/home/`, `/clips/discover`, `/clips/get_blend_medias/` | Reels feed + discovery + Blend reels | Yes |
| `/discover/ayml/`, `/discover/sectioned_ayml/`, `/discover/chaining/`, `/discover/recommended_accounts_for_category/`, `/discover/suggested_businesses/`, `/discover/recs_from_friends_suggestions/`, `/discover/recs_from_friends_user_info/`, `/discover/fetch_suggestion_details/`, `/discover/account_discovery/`, `/discover/reshare_suggestions/`, `/fbsearch/accounts_recs/`, `/friendships/feed_favorites_suggestions/`, `/friendships/share_to_friends_story_suggested_users/`, `/direct_v2/search_friending_suggestions/`, `/business/discovery/suggest_business/` | Suggested-account recommendations (profile "Suggested for you", stories-tray injected accounts, search null-state recs, post-follow chaining, friend/business suggestions) | Yes |
| `/api/v1/ads/` (all `ads/*`, including `async_ads`, the ads injected between Reels and Stories), `/feed/injected_reels_media*` (story ads), `/feed/async_ads_ranking/`, `/feed/shop_everything_feed_of_ads*`, `/feed/user_interests_contextual_feed_of_ads/`, `/discover/chaining_experience_contextual_ads/`, `/discover/chaining_experience_notification_ads/`, `/direct_v2/ads_for_ctd_ads_thread_view/`, `/direct_v2/should_show_ad_responses_tab/`, `/profile_ads/get_profile_ads/`, `/stories/stories_high_intent_discovery_ads/`, `/stories/stories_intent_aware_ads/`, `/commerce/product_collections/ads_collection_page/` | Sponsored ads injected into the feed, stories, profile, DMs, Explore chaining and commerce | Yes |
Note: despite the name, `/feed/reels_tray` is the stories tray endpoint in Instagram internals.

Content selection is restricted to Instagram hosts and uses `String.contains()` on the URI path. Instagram changes URL shapes over time; adjust the rules in `extensions/.../Block.java` if a block stops matching.

## FeurStagram release revisions

A numeric suffix such as `v455-0-0-51-72-1` identifies a new patch release on the
same Instagram base. `ReleaseVersion` maps that base to the revised updater identity;
Instagram's package version and network identity remain unchanged. When preparing
another revision, update that mapping. Other Instagram bases keep their original
release identity until explicitly revised.

## Project structure

```
FeurStagram/
├── build.sh                      # Build the bundle and apply it to an APK
├── patches/                      # Patches (Kotlin): where to inject, by fingerprint
│   └── src/main/kotlin/com/feurstagram/patches/
│       ├── network/              # Response filtering + feed-item filter + following-feed
│       ├── telemetry/            # Analytics event queue
│       ├── links/                # Links opened outside Instagram
│       ├── ui/                   # Comments, Notes, popups, Meta AI
│       ├── shared/               # Helpers and anchors used by several patches
│       ├── settings/             # Settings entry points (tab bar) + Back history
│       ├── quoicouview/          # Stories tray as a row of the Direct inbox
│       ├── signature/            # Signing-cert trust bypass (deep links)
│       ├── display/              # Force SDR (disable Instagram's forced HDR window)
│       ├── debug/                # ADB settings bridge (dev only, --debug)
│       └── clone/                # Side-by-side package/label rename
└── extensions/                   # Runtime code (Java), compiled and merged in
    └── .../com/feurstagram/extension/
        ├── Toggle.java           # Every setting: key, default, page, wording
        ├── Config.java           # Stored values, permanent lock, what applies now
        ├── Block.java            # URI blocking rules + feed, tray and inbox filters
        ├── ResponseFilter.java   # Empties blocked content in responses
        ├── SearchResults.java    # Reels out of search and hashtag results
        ├── Telemetry.java        # Analytics uploads and event queue
        ├── Popups.java           # Toasts and server-sent promotions
        ├── MetaAi.java           # Meta AI out of search
        ├── ExternalLinks.java    # Links opened outside the in-app browser
        ├── LimitFeed.java        # Following-feed header rewrite
        ├── Display.java          # Window colour-mode control (Force dark / SDR)
        ├── LayoutPasses.java     # The one layout listener and its steps
        ├── Ids.java              # Instagram's views by resource name
        ├── Hiders.java           # Nav-tab / Notes / Instants hiders + landing redirect
        ├── HiddenTabSwipeSkipper.java  # Keeps swipes off hidden tabs' pages
        ├── Quoicouview.java      # Quoicouview mode: inbox row hooks + story launch
        ├── StoriesTrayRow.java   # The inbox row type that holds the stories tray
        ├── QuoicouviewIntro.java # One-time card presenting Quoicouview mode
        ├── Settings.java         # Settings pages
        ├── Ui.java               # Palette, type, shapes, windows and rows
        ├── Failures.java         # Logs each hook that fails, once
        ├── DebugBridge.java      # Dev-only ADB bridge over the settings (--debug builds)
        └── UpdateChecker.java    # On-launch GitHub release check
```

## Design

FeurStagram's own screens follow Material 3 Expressive in a monochrome dark scheme —
white is the only accent, and everything is built in code because the mod has no
resources of its own. The tokens, shapes, type scale, component rules and the
window-inset requirements are written down in [DESIGN.md](DESIGN.md); read it
before changing or adding any UI.

## Debugging

A hook that no longer fits Instagram is logged once, with the name of the feature, and
leaves Instagram as it is:
```bash
adb logcat -s FeurStagram
```

## Updating for new Instagram versions

Because patches are fingerprint-based, a new Instagram version usually just
needs a rebuild (`./build.sh <new-instagram.apk>`), which lists every patch that no
longer applies. If Instagram restructures a
targeted area, only the affected fingerprint needs adjusting.
