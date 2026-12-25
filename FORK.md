# Listen (personal fork of SimpMusic)

A private fork of [SimpMusic](https://github.com/maxrave-dev/SimpMusic) v2.5.0 (GPL-3.0) with a
streaming-app look, its own recommender, open podcasts and audiobooks, and a TV layout.

## What this fork changes

| Area | Change |
| --- | --- |
| Theme | Near-black layers, white titles, grey secondary text, saturated accent (default mint `#2EE6A6`; Settings > custom theme color changes it) |
| Bottom bar | Full-width Home / Search / Your Library row that fades into black (liquid glass setting still brings back the capsule bar) |
| Mini player | Card tinted from the artwork, square cover, plain heart and play icons, thin progress line |
| Chips | Filled grey pills, accent fill when selected |
| Home | The All page is built by the fork's own recommender, not by YouTube (see "The own recommender"); no YouTube Music podcast cards or podcast chart |
| Podcasts | Home's Podcasts chip reads open sources only: Apple's podcast catalogue and charts (keyless) with fyyd.de beside it for search, each show's RSS feed for episodes, played by the music player. Audiobooks come from archive.org's LibriVox and Persian collections and from YouTube playlists |
| Search | Large title and a white search field; one request answers All (see "Search") |
| Library | "Your Library" title, + button for a new playlist, Playlists / Podcasts / Downloaded first |

Files touched are under `composeApp/src/commonMain/kotlin/com/maxrave/simpmusic/` (theme, `ui/component`,
`ui/screen`, `viewModel/HomeViewModel.kt`), plus `androidApp/build.gradle.kts` for signing.

## Android TV

The same APK installs on Android TV: the manifest declares a `LEANBACK_LAUNCHER` entry and a home
screen tile (`androidApp/src/main/res/drawable-xhdpi/tv_banner.png`), and marks touchscreen as not
required. The wide layout (navigation rail) is what a TV shows. A 32-bit TV takes the
`armeabi-v7a` APK; the update picks the right file by itself.

What is different on a TV (`isTelevision()`, the `leanback` system feature):

- **Sign-in is a QR code.** The YouTube sign-in screen and Settings → Devices show the login sync
  dialog the Desktop shows (`ui/component/LoginSyncHostDialog.kt`): the phone app scans it and sends
  its sign-ins over the local network. For that the host side of login sync also runs on Android
  (core: `LoginSyncServer` in loginSync's `commonMain`, `LoginSyncHostRepositoryImpl` in
  `data/src/jvmAndroidMain`, compiled by both the Android and JVM source sets).
  The code is a link of Listen's own (`listen://sign-in`, library sync `listen://sync-pair`), so the
  phone's camera app opens it too: `App.kt` hands it to the sheet through `utils/DeviceLink.kt`. The code
  held `simpmusic://login-sync` before, which opened the phone app and got "link is not supported"
  (owner, 2026-12-24); that form is still read. A link is followed only to an address on the home
  network, and "Trust this device?" and the choice of accounts stay.
- **Focus is a fill, not a frame** (`ui/theme/TvFocus.kt`): the item the remote is on is washed with the
  accent. It does not grow: rows cut what reaches past their first card's edge. The owner finds outlines crude. It is provided as
  `LocalIndication`; Material components with their own ripple get a strong focus tint.
- **Back returns to the card** a page was opened from (`TvReturn`): the place of the pressed card is
  kept per back-stack entry, and whatever stands there after coming back takes the remote.
- **Back on Home** turns Podcasts or Audiobooks back to music, goes to the top of the page, and then
  asks for a second press before it leaves the app.
- **Text fields open on OK** (`TvTypeOnOk`), not on focus, so the keyboard does not cover the page on
  the way past. Sliders leave with Up and Down (`tvSlider`). The equalizer: Left and Right choose a band, OK
  takes hold of it. A playlist's order: OK picks a song up, OK puts it down.
- **Text is 1.2 times a phone's**, and nothing to read or press is within 48dp of the sides.
- **Voice**: the microphone in Search (the system's speech prompt), and "Play … on Listen"
  (`MEDIA_PLAY_FROM_SEARCH` and the media session's search query).
- **Switching the TV off pauses the music** (`SimpleMediaService`, screen-off on leanback devices).
- To see the TV layout on a phone emulator: `adb shell settings put global listen_tv 1` (dev builds).
- **One bar of controls** across the top, in place of the side rail
  (`AppNavigationRail(topBar = true)`): the name, the tabs (Home, Podcasts, Audiobooks, Search,
  Library, then Mix and Analytics), the playing song's cover (opens the player) and Settings. Home's own row of avatar, chips and Create is not drawn on a
  TV: two rows of controls above the page made it unclear where the remote would go. Podcasts,
  a chip on a phone, is a tab there (`TvHomeMode`); the Mood chip has no TV counterpart.
- **A shelf is a title and a row of cards.** The recommender shelves' Play and refresh buttons
  are not drawn on a TV: Down goes shelf to shelf, Left and Right along the cards, OK plays from
  that card, holding OK opens "don't recommend this". A menu opened by holding OK ignores that press
  until it is let go (`ignoreHeldOk`, in every bottom sheet through `SheetSurface`); a new popup menu needs it too.
- **A focused card stops above the mini player** (`TvBringIntoViewSpec`'s `coveredEndPx`), so its
  title can be read.
- **Where the remote goes.** Down from the top bar leads into the screen under it: its header if
  it marks one (Search's field, `TvPageFocus.header`), else its page (`tvPage`), else whatever the
  screen holds (`tvContent` around the navigation graph), asked in that order (`tvDownToScreen`).
  `FocusRequester.requestFocus()` answers false for a target that is absent; it does not throw, so
  "did not throw" must not be read as "took focus" (`tvTake`). A page opened from inside another
  takes the remote with it, and so do search results once they arrive; otherwise focus falls back
  to the Home tab when the pressed card goes away.
- **Covers are shown whole** (`ui/component/WholeCover.kt`): in their own shape, never cut to a square.
  Books and videos have wide covers with the title at the edges. Without lyrics the large cover on the
  right is the only one.
- **15 and 30** (`ui/component/SpokenControls.kt`) are drawn: a ring with an arrowhead and the number in
  its centre. Text laid over an icon sat in a corner on the TV.
- **The player.** A song started from a page opens `TvNowPlaying` at once; it also opens by itself
  after 90 seconds without a key while music plays. Twenty seconds idle there leaves the cover
  and the lyrics only; any key brings the buttons back with Play selected. Back closes it through
  `PlatformBackHandler`: on Android 14 Back does not arrive in a dialog as a key event. Lyric
  lines are not focusable on a TV. A song counts as chosen only within seconds of OK, so the queue
  moving on by itself opens nothing. Its second row has like, add to playlist, queue, video and
  the song menu (artist, album, sleep timer, speed). Thumbs-down offers "Don't recommend" for the song or the
  artist; choosing the artist also steps past every song of theirs still in the queue.
- **No blur and no Home glow.** A system trace on the Google TV Streamer showed the app's own work
  under 3 ms a frame while the graphics chip took ~45 ms to paint Home: the glow is five see-through
  layers the width of the screen. Without it Home paints in ~4 ms. Blur is off for the whole tree
  (`LocalHazeBlurStyle`), so bars draw the opaque fallback their style names.
- **Home has a hero** (`ui/component/TvHero.kt`): under the chips, the card the remote is on is
  drawn large (cover, title, the line under it), as Spotify's TV app does. Home provides
  `LocalTvHero`; a card reports itself with `Modifier.tvHero(...)` (or `rememberCardHover`'s `hero`)
  when it takes focus, and a card that does not leaves the hero on the previous one. The hero is
  part of the header, so Home's page keeps the focused shelf the header's measured height down
  (its own `LocalBringIntoViewSpec`), while rows keep the app-wide 150dp. It has no artwork
  backdrop, for the reason the glow is gone.
- **Down from a floating header reaches the page** (`ui/component/TvKeys.kt`: `tvPage` on the page,
  `tvDownTo` on the header; Home, Search, Library). The pages scroll under their header, so they
  start level with it, and arrow-key focus search only takes a group for Down when its top edge is
  below the focused item's. A screen with a floating header and no `tvDownTo` traps the remote in
  the header.
- **The focused item sits 150dp in from its list's leading edge** (`TvBringIntoViewSpec`), clear of
  the header, with the previous card peeking in on a row.
- **One focus target per card.** Cards had `focusable(true)` above their `clickable`; the remote
  landed on the outer one, where OK does nothing. Marquee text lines use `focusableUnlessTv()`.
- **Pull-to-refresh hides itself under key input** (`ui/component/PullRefreshKeys.kt`): moving focus
  up at the top of a list counts as a pull that keys never release.

The dev build is **not debuggable** (`isDebuggable = false` in `androidApp/build.gradle.kts`).
Android runs a debuggable app in its interpreter with nothing compiled, which made every frame take
about 150 ms on the Streamer. `BuildConfig.DEBUG` follows that flag, so the code reads
`BuildConfig.DEV_BUILD` instead. To attach a debugger, flip the flag locally.

- **Lyrics on the TV** (`ui/component/TvLyrics.kt`, `LyricsView(bigScreen = true)`): the sung line is large and
  bright and the page moves with it. Lyrics that came without times stand still in every other view, since a phone
  can be scrolled; on the TV they follow a guess made from the length of the lines, for drawing only. Guessed times
  are never stored, and nothing marks a guessed line as exact.
- **Word fill** (`extension/RichSyncPace.kt`, all devices): a source's word times often end well before the next
  line starts, so a line filled up and then waited. The fill is stretched to the start of the next line, except
  over a real pause.

## Icon and banner

"Listen" in white Helvetica Bold on a navy gradient (`#041023` bottom-left to `#084367` top-right)
over a cyan bar (`#3DBEEC`): the look of the owner's other TV apps (Watch, شبکه نمایش خانگی in
`alphadl-tv`). The launcher icons, the adaptive icon (`drawable/ic_launcher_bg.xml` +
`mipmap-*/ic_launcher_foreground.png`) and the TV tile (`drawable-xhdpi/tv_banner.png`) are
generated; the TV top bar draws the same mark in Compose.

## Podcasts from open sources

YouTube Music's podcasts are gone from Home: every card YouTube marks as a podcast (an episode's
`MUSIC_VIDEO_TYPE_PODCAST_*`, an `MPSP…` show or `MPED…` episode page) is filtered out, shelves
left mostly empty (half or more removed) are dropped, and the chart's podcast shelf is hidden
(`utils/YouTubePodcastFilter.kt`). Two catches go by shape, since YouTube does not label them:
episode rows sent as multi-row list items, and any video (not a song) of 20 minutes or more, which
is how video podcasts and interview clips arrive. The second also hides long DJ sets and concerts
from Home.

The Podcasts chip searches Apple's podcast catalogue (iTunes Search, keyless) and
[fyyd](https://fyyd.de) together, takes its charts from Apple, and reads episodes straight from the show's RSS feed, skipping video enclosures.
Followed shows are stored on the device (DataStore key `open_podcast_subscriptions`).

Episodes play through the music player itself (`podcast/OpenPodcastPlayer.kt`): the track id is
`DirectAudio.idFor(audioUrl)` (`"podcast:"` + base64url of the file URL, defined in core), which core
resolves straight to that URL and for which it skips everything YouTube-only (radio, SponsorBlock,
formats, watch-time pings, scrobbling, listening analytics; the app also skips lyrics and canvas).
So an episode gets the normal mini player, Now Playing, notification and lock-screen controls, on
Android and Desktop. The app remembers where each episode was left (DataStore key
`open_podcast_positions`, keyed by the feed's guid, since hosts change the file's address) and starts
it there. Followed shows are checked for new episodes in the background, which notifies.

### Podcasts for you

**Language and words (2026-12-24)**: `SpokenLanguage` reads the language off a title's letters, so somebody who
hears Persian shows gets no Arabic, Urdu or Kurdish ones, whatever the feed says. A word met in one title
is no reason to suggest anything: a phrase counts from two episodes on, a single word from two shows or three
episodes.

The page leads with the listener, not the charts: "Your shows", "New from your shows" (the newest
episode of each followed show from the last month), "Podcasts for you" and "Episodes for you".
Trending is a card at the bottom that opens its own list.

`podcast/PodcastRecommender.kt` builds the suggestions from the followed shows and the plays
(recorded since this feature, DataStore `open_podcast_history`; a played show weighs more than a
followed one, recent plays most; six shows at most). Each is looked up in Apple's podcast catalogue
(iTunes Search, keyless) for its genres. Candidates: for a Persian show, catalogue searches for the
words Persian shows of that genre carry in their names (History: «تاریخ», True Crime: «جنایی»…)
plus a wide search for «پادکست فارسی»; for any other show, Apple's US chart of each genre.
`PodcastTaste.rank` (pure, `PodcastTasteTest`) scores a candidate by the share of genres it has in
common with each of the listener's shows, a tenth of that across languages, less for a show silent
for months or with under five episodes, and takes at most eight suggestions per show of the
listener's. Each suggestion says which show it resembles. The newest episode (90 days at most) of
the ten best becomes "Episodes for you". Built once a day and when the listener's shows change,
kept in DataStore `podcast_for_you_cache`.

Closeness of audience comes from Apple's own page of each show, which lists fifteen or so under "You
Might Also Like" (`PodcastListeners`, read from the data in the page, asked for once a week per show).
It is the strongest source of the suggestions, and is shown as it is on Home and on the Podcasts page:
**Popular with listeners of <show>**, for up to three shows of which two episodes were played (one, for a
followed show), without shows the listener knows or in languages they do not listen in. A listener with
no followed or played show gets a hint and no suggestions.

Not covered: YouTube podcast results in Search and YouTube podcasts already saved in Library still
open YouTube pages, and a YouTube radio can still slip in an episode (the queue code is in `core`).

## Audiobooks

Home has an Audiobooks chip (a tab in the TV's top bar). Its books come from open sources:

- **archive.org, Persian.** `scripts/audiobooks/persian_ids.txt` lists the items that are real
  books (about 240: novels, non-fiction, the Shahnameh, tales), chosen by hand from everything
  archive.org holds in Persian, most of which is music, sermons and Russian audiobooks with
  machine-translated titles. Items newly tagged as a Persian audiobook are added by a search.
  Uploaders leave titles such as "Track 07 01" and put the book's name in `creator` or `subject`;
  the script reads the name from there and adds the writer of the best known books.
- **archive.org, English.** LibriVox's most downloaded recordings and this month's.
- **Podcast feeds.** Persian audiobooks, stories, radio plays, children's tales and readings of
  the classics (Shahnameh, Masnavi, Hafez, Saadi, the Thousand and One Nights) published as a feed,
  one episode a chapter, found through Apple's podcast search (about 160). A feed is kept when its
  name says what it is, its Apple genre is a book-like one, and it is not a book summary, a lesson
  or an Arabic or Urdu show. Three shelves: books and stories, the classics, for children.
- **Ganjoor.** Classical Persian poetry and prose recited on ganjoor.net (api.ganjoor.net, about
  31,000 recitations, 13,500 poems). A book is a work (Golestan, Shahnameh, Tarikh-e Beyhaghi) or,
  when a work's sections are large, one section (Hafez's ghazals, a daftar of the Masnavi); one
  recitation per poem, the one Ganjoor lists first; more than 600 poems are listed in parts of 500.
  The script writes each book's chapters to `data/audiobook_chapters/gj/<book>.json` and the
  catalogue names that file (`source: "list"`), so the app needs one request and no Ganjoor API.
  The cover is the poet's portrait. Ganjoor gives no running time, so these books show none.

`scripts/audiobooks/build_catalog.py` writes `data/audiobooks.json` (books, shelves, all-time and
last-month download counts); the `audiobooks` workflow runs it every Monday. The app reads that
file (`audiobook/Audiobooks.kt`) and asks archive.org's metadata API, or the feed, for a book's
chapters when it is opened, so the catalogue holds no file links. Search looks in the catalogue,
then in archive.org itself, and lists YouTube playlists for "کتاب صوتی <query>" ("<query> audiobook" in
Latin letters) that are called a book and carry the words asked for.

- **A title is the uploader's own.** YouTube translates titles in its search answers, so a Persian
  search named "The Empty Tent" «چادر خالی» and it was listed as a Persian book. Each new video is asked
  for its own title (YouTube's embed address, never translated) and is judged by that; books listed
  before that are looked at once (`check_titles`, marked `own`). The app takes a corrected name over
  everywhere a copy was kept (`takeOverNames` in `OpenPodcastPlayer.kt`): saved and started books, the
  queue and its parts, and the stored track the small player shows. It asks for the list again when its
  copy is five minutes old, and shows the copy it has meanwhile.
- **YouTube, in Persian and English.** Three kinds of search, once a week, with everything found kept:
  - `youtube_books.py`: Persian books uploaded as a playlist. The title must name one book, the videos must carry
    that name, and the parts must run forwards. A book stays until its playlist is gone.
  - `finds.py`: whole books in one video of an hour or more, from the most viewed, the newest and the best
    matching results for "کتاب صوتی", "persian audiobook", "full audiobook" and the like.
  - `finds.py`: titles that are popular or new on Audible (Amazon's audiobook shop), Apple Books and Spotify
    (`spotify_names.py`). Their sound is locked there, so only the names are used: each is looked for on YouTube
    until it is found. Audible's and Spotify's addresses are the ones their own apps use, not a public API; a shop
    that does not answer is left out of that run.
- **"Best sellers" and "New releases"** are the first two rows (`shop_shelves` in `finds.py`): the shops' English
  titles that can be played, the most listened first, with the shop's cover. They used to stand between other books
  with nothing to tell them, and the owner never saw them. Audible's own best-seller list is mostly this week's
  unknown books and next year's announcements, so every genre's list is read and the number of listeners' ratings
  decides which are known (`WELL_KNOWN`, `NEW_KNOWN`). The shop's length tells the book from a sample or a whole
  series under its name (`right_length`).
- **What the search remembers** is `data/audiobook_finds.json`: the channels that publish audiobooks (read in
  full on the first visit, then only for what is new) and the shops' titles, found or not. Nothing is removed.
- **Long videos in parts.** For a book in one video the job writes the chapters the uploader marked (YouTube's
  chapters, or times in the description) to `data/audiobook_chapters/yt/<video>.json`; a video of more than an
  hour without marks is cut into pieces of about half an hour by the app (`audiobook/LongVideos.kt`). The player
  has one track for the video; a part is a place in it, with its own progress, and one download serves all parts.

A book plays through the music player as a queue of its chapters (`OpenPodcastPlayer.playBook`),
each a `DirectAudio` track like a podcast episode. The position in a chapter is kept with the
podcast positions; the chapter reached is kept per book (DataStore `audiobook_progress`), which
fills "Continue listening" and the Resume button. Holding a book there opens a menu that removes it from the row; the place is
kept, and listening on brings it back. Saved books are in `audiobook_saved`.

Looked at and left out: a wider archive.org search (what it adds is Russian audiobooks with
machine-translated Persian titles, music and sermons). Not there: books that only
exist in paid apps (Navaar, Fidibo, Taaghche), which have no open source.

- **Rows speak for Listen** (owner, 2026-12-24): no row, title or description says which site a book, playlist
  or show is from. `build_catalog.py` names the rows (`SHELVES`), joins the ones that came out the same (`MERGED`)
  and cleans the books' texts (`unnamed`); in the app `utils/OwnWords.kt` does it for what the services write
  themselves. A service is named only where the user deals with it: pasting a link, signing in.

## The own recommender

YouTube's recommendations are not used: not its Home, not its song radio, not its "up next".
`recommendation/engine/` builds all three on the device.

**Spotify finds the songs, the engine ranks them (2026-12-07).** Spotify's song radio ("Go to song
radio") is the best "this song goes with that one" signal there is, learned from what its listeners
play together, song by song. `SpotifyCatalog` reads it the way the web player does, with the
anonymous token any visitor gets (no account): the song's Spotify id from `pathfinder`'s
`searchTracks`, its radio playlist from `inspiredby-mix`, and the playlist's 50 songs from the public
embed page (the Web API's playlist route answers the shared anonymous client with 429). Ids are kept
60 days and radios 7 in `files/recommender/spotify.json`. `SpotifyBlend` (pure, `SpotifyBlendTest`)
sums every radio that names a song, weighted by how much the listener likes the radio's seed and by
the song's place in it, then applies the listener's own record below: hidden artists out, disliked
ones held back, Thompson sampling on what earlier recommendations did.

- **Home**: "Like what you play" and "Same vibe, new artists" come from the radios of eight
  favourite songs (drawn by liking, one per artist where possible). Songs already played or offered
  in the last 14 days are left out.
- **Radio**: the seed's Spotify radio, 12 songs a batch; when it is used up, the radio of the latest
  song of this radio heard through. Songs played in the last day and artists skipped in this radio
  go to the back or out.
- **Mixes**: the radios of the group's favourite songs, opening with the card's artist.

When Spotify cannot be asked or has nothing (fewer than 8 songs), each of these falls back to the
artist-map method below, which is unchanged. YouTube is still where a song is played
from and where a song another catalogue names is found (`YouTubeMatcher`), and the Mood chip still
opens YouTube's mood pages.

How it decides (`TasteEngine.kt`, pure and tested by `TasteEngineTest`):

1. **Taste.** Every play is a signal, not a count: heard to the end is a yes (1), skipped in the
   first third is a no (-0.6), in between counts its share, and all of it fades with age. Two
   profiles are kept, a short one (half-life 14 days) and a long one (180 days), blended 55/45, so
   a week of one album does not erase years of taste. A like never fades.
2. **The artist map.** "Listeners of A also play B" links from two independent sources: Deezer's
   related artists and ListenBrainz's similarity, which is computed from what people play in one
   sitting (it knows Persian artists; lists are shorter there). A link both name is stronger than
   either alone (noisy-OR). The map is kept in `files/recommender/artist-map.json` and grows a few
   artists per build; links are refetched after 45 days.
3. **The walk.** Candidates are not "the neighbours of the top artists". A personalized PageRank
   walk starts from the whole taste (or from a radio's song), follows links several steps out and
   keeps returning home, so an artist reached along many paths from many favourites scores high
   even when no single favourite names it. The same walk from the artists the listener skips is
   subtracted, and big stars everyone links to are damped.
4. **Taste groups.** The listener's artists are grouped by the map (label propagation). Each
   group gets a share of every shelf, weighted so a small group is heard, and a mix card of its own.
5. **Learning.** What was offered is logged (`offered.json`). A recommendation played through
   counts for its artist, a skipped one against, and each artist's chance is drawn from that record
   (Thompson sampling). A song offered and not played rests for 14 days.
6. **Order.** The same artist is kept apart; new songs are woven with songs from the history by
   artists in the same neighbourhood.
7. **Scenes.** Label propagation over the whole map groups artists whose listeners overlap, which
   in practice follows language and country more than genre (Persian pop and Persian rap sit
   together, apart from Western pop). A radio or a mix rates artists outside the scene it starts
   in at 0.15, so a Persian song's radio stays Persian without any catalogue stating a language.
8. **Hidden.** A long press on a recommended song (holding OK on a TV remote) offers "Don't
   recommend this song" and "Don't recommend <artist>" (`ui/screen/home/RecommendationActions.kt`,
   stored in `hidden.json`). A hidden artist is never picked, alone or as a guest, and counts
   against the artists near them the way a skipped artist does. The same menu lists what is hidden
   and brings it back.

A device with little history of its own (under 150 plays: a TV just signed in) also reads the
signed-in account's listening history and liked songs from YouTube Music. That is what the
listener played, not what YouTube suggests.

Where it shows:

- **Home, All page**: "Your top mixes" (one per taste group; a mix opens with up to three songs
  by the artist on its card, and a group whose artists the catalogue does not know gets no card),
  "Like what you play", "Same vibe, new artists" (artists never played), then the history shelves
  below. The All page does not request YouTube's Home at all, and YouTube's chart block (video
  charts, top artists, trending) is not on it. A listener with no history gets Deezer's chart until there is
  something to learn from. A pull to refresh deals the next set.
- **Radio**: what follows a song, "Start radio", and the continuation of any queue come from
  `RecommendationEngine.radio` (core asks it through `OwnRadio`; with no answer it falls back to
  YouTube's radio so a queue never just stops). It starts mostly from the song's artist plus the
  part of the listener's taste that is close to that artist, and later batches drift to where the
  radio has got to. Artists skipped in the last hours of the radio are held back.
- **After a playlist or album ends**: the endless queue setting is on unless switched off, so the
  queue carries on with the own radio of its last song.
- **The queue never ends while endless queue is on (2026-12-07, core).** It used to stop in four
  ways, all fixed in both handlers (`MediaServiceHandlerImpl`, `JvmMediaPlayerHandlerImpl`): a queue
  with no playlist id (one song, a mix, a device-built list) returned from `loadMore` before the
  endless branch; a radio that ran out ("Already in radio mode") returned with the queue still marked
  as loading, which blocked every later `loadMore`; a refill asked for while the queue was still
  loading was dropped; and one failed or empty radio ended it. Now: a missing id goes to the endless
  branch, a radio that runs out starts another, a refill waits for the load (`keepQueueAhead`),
  `getRelated` tries up to four recent songs as seeds, and Next at the end of the queue (or the
  queue ending) fetches more and plays the first song that arrives (`continueWhenMoreArrives`). Next
  stays enabled there. Podcast episodes are left alone.

Limits: the map knows artists, not individual songs' sound (no tempo or mood matching); a
recommended song is one of the artist's top songs on Deezer, found on YouTube by name, so a wrong
match is possible; the first build on a new install takes up to a minute because MusicBrainz, which
turns a name into the id ListenBrainz needs, allows one request a second.

## Home's history shelves

Under the recommender's shelves, three more built from the local play history and Deezer's public
API (no key; `recommendation/DeezerCatalog.kt`, `HomeShelvesLoader`), once a day, cached in
DataStore (`home_shelves_cache_v2`):

- **More like <artist>**: the top song of each artist related to one the listener plays.
- **New releases for you**: releases of the last 120 days by the listener's top artists.
- **Albums featuring songs you like**: the albums behind the most played songs (local only).

Deezer only supplies names and covers: a card is matched on YouTube Music when it is tapped
(`YouTubeMatcher`). The match has to agree in its title, in its artist (or, failing that, in length
to three seconds) and in which recording it is: a live take, a remix or a cover is another song. When
nothing agrees nothing is played, where it used to play the first result, some other song. Matches
are kept (`MatchStore`), so a name is searched for once.

## Search (2026-12-23)

- **One request.** The All page is YouTube Music's own unfiltered search page
  (`YouTube.searchOverview`, parsed by `SearchOverviewPage`), with its top result, its order and its
  "Showing results for" correction, in place of seven filtered searches merged on the device. A
  filter chip asks its own search, a page at a time.
- **One gate** (`core/data/.../search/SearchGate.kt`) for every search the app makes. The listener's
  own never waits. Background ones (matching names for Home) are spaced 400 ms apart, and pause
  after a 403 or 429: a burst of them at launch is what got a home network blocked.
- **A refusal is not "no results".** `SearchOutcome` is Found, Blocked or Failed; the page says which
  and offers Retry.

## Starting a song sooner

- The stream URL is no longer held back by a Tidal lookup. Upstream fetched a song's tempo and key
  from Tidal (for DJ-style crossfades) before handing the URL to the player; it now happens after.
- `recommendation/StreamPrewarmer.kt` resolves streams ahead: the first four songs of each
  recommender shelf when it loads, and on a TV the song the remote rests on for half a second. A
  resolved stream is stored for its lifetime (about six hours) and the player uses it.

## Downloads and unavailable songs (2026-12-24)

- **Tried on a slow line and left out (2026-12-24).** Through a proxy that limits everything to 0.5 to 0.6 Mbit/s:
  letting the next songs wait until the playing one is well ahead made skipping worse; not resting an extraction
  tier for time-outs made every start slower, since the tier is asked again each time; reading only 20 s of a
  waiting song made no difference that could be told from chance. At 1.5 Mbit/s the app skips without a wait as it
  is. The emulator's own network throttle gives a few kbit/s whatever is asked, so it proves nothing.
- `RangedDataSource` downloads from YouTube's media servers in 5 MB ranges, as playback does. Asked for a
  whole file at once they send it at little more than playing speed (over 20 s for one song, now about 5).
- When a server turns an address down (403, 410), the stored address is dropped, so the next try resolves a
  new one. Before, all retries used the refused address and the download failed for good.
- Rows YouTube marks `MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT` are left out of playlists and of their
  song count: they can only fail when tapped (33 of 59 songs in one Shajarian list).
- A song that is not on the device, started without a network, says so and plays once the network is back.

- A playlist made on this device has its songs' covers: four in a square, or the first one when it has fewer
  than four different ones (`playlistPictures`). A picture of its own still comes first.
- Books without an uploaded picture (their archive.org "cover" is a grey sound wave) have an empty `cover` in
  `data/audiobooks.json` and get a drawn one with the title.
- **The queue is saved with its song.** The position is written every few seconds, the queue only on a pause or a
  song change; an app closed by the system in between came back with the new song in front of the old queue. The
  periodic save (`mayBeSaveRecentPosition`, both handlers) now writes the whole queue when it is not the one saved last.
- **Sheets that are always dark set `contentColor = Color.White`**: Material picks the clock and battery colour from it.

## Playlists from a link, charts and recommended playlists

Since 2026-12-24 no playlist is built into the app: the daily snapshot (`data/spotify_playlists.json`), its
workflow and its cards are gone. Playlists come from three places, all read when they are asked for.

- **From a link** (Library, +, "Add a playlist from a link"; `library/link/`): a playlist of Spotify, YouTube,
  SoundCloud, Apple Music, Deezer or TIDAL becomes a playlist in the library at once, or a profile, whose public
  playlists are listed to choose from. `SourceReader` reads the public pages, no account and no key. It **follows
  the original** (`FollowedPlaylists`): read again when it is opened, every hour while the app is open and every
  six hours in the background; songs added, moved or taken out there change here too. A song taken out here by
  hand stays out. What is known lies in files of the `recommender` folder (`followed-*.json`), not in Room.
- **Songs** are looked up on YouTube Music by name, length and artist; one that is not there is taken from
  SoundCloud. While YouTube refuses to be searched, SoundCloud's version stands in and is swapped for YouTube's
  later, unless the song was liked or downloaded in the meantime.
- **SoundCloud as a backup** (`soundcloud/`, core's `BackupAudio`, ids `soundcloud-<id>`): only streams SoundCloud
  serves openly; nothing that is locked. Used too when a YouTube song cannot be played or downloaded.
- **Charts** (`chart/`): a tile on Search that opens a page laid out as Spotify's: its own Charts page read live
  (featured, weekly and daily, every country), with Iran, which Spotify has no chart of, beside the world's in
  each row and in a row of its own, from FarsiChart's playlists. YouTube Music's charts stand in while Spotify's
  cannot be read. FarsiChart's playlists only take songs Spotify has, so opening one reads the chart it is filled
  from (`FarsiChartLists`) and puts the songs Spotify lacks where the chart has them.
- A stream address is checked before every song (2026-12-24, `checkAudioAddress`): headers only, for the audio
  that will play. About one address in six from YouTube served the first megabyte and answered 403 to the
  rest, so the song sat silent for 4-5 s or failed. Such an address is replaced by a new one at once (3 tries
  a tier, not counted against the tier), and the player no longer asks a refused address again.
- A list played by name (`NamedSongsPlayer`: charts, mixes, picks) adds its songs only after the first song's own
  queue load is done, and goes by the player's real position. Before, songs went in twice and the list ended
  after 13. `NamedSongsPlayerTest` covers both.
  Iran's covers are drawn in the app the way Spotify draws a country's (`ChartCoverArt`). The page's id and query
  are in `data/spotify_web.json`.
- **Playlists for you** (Home, `recommendation/picks/`): real playlists of Spotify and YouTube, not made here. The
  own recommender's artists and the artists around them give the listener's taste and scenes; playlists found
  through them are opened and scored by the share of their songs from those artists, by scene and by language.
  A list of one artist, or mostly of strangers, is left out. Rebuilt daily.
- **More like <playlist>** (Home, `PlaylistShelves`, `PlaylistKinship`): two playlists a day, of the library or
  opened and played (`PlaylistVisits`), each with others close to it. Candidates come from the playlists around its
  main artists (Spotify, Deezer) and a search for what its name means; each is opened and scored by how near its
  artists are to the source's on the artist map, by the artists they share and by meaning. `PlaylistMeaning` reads
  a name in English and Persian: workout, sad, party, rap, old... so a sad list is not answered with a party one.
- **Love songs, Workout, Sad songs...** (Home): two of nine moods a day, those of the listener's own playlists more
  often. Searched in the words of the listener's scene ("persian sad", "غمگین ایرانی"), which are not listed anywhere:
  they are the words the playlists around the listener's artists have in common. Judged like "Playlists for you".
- **Best of artists, Popular radio** (Home): Spotify's "This Is" and radio playlist of the listener's artists, weekly.
- **Jump back in** (Home): the podcasts, linked playlists, albums and artists used last that the tiles do not show.
- **Your favourite artists** (Home, `recommendation/HomeHistory.kt`): counted by id and, for songs that came from
  a playlist read by name and so have no artist id, by name. Their pictures come from Deezer; the artist's page is
  looked up on YouTube Music when it is opened, not before.
- **Search**: Back goes from the results to the page with the tiles, and only then to Home.

## Updates

Every return to the foreground reads `listen-update.json` from the `latest` release (a plain file
download, no GitHub API and so no hourly limit). It names the build (CI's run number, also baked into
the APK as `FORK_BUILD_NUMBER`), the files per processor with size and SHA-256, and `minimumBuild`.

- Asked at most every ten minutes (four hours until 2026-12-24, which hid a new build for that long). "Not now"
  hides that one build only; "Check for update" in Settings asks at once.
- A newer build shows a card on Home and a row in Settings; the app stays usable. The download can be
  resumed and is checked against the SHA-256 before Android's installer gets it.
- **What's new**: rewrite `.github/whats-new.md` with every push to `main` that changes the app: a few plain
  lines about what people will notice. The build stops when it was not touched since the last release.
  `publish-latest.sh` adds the list to `notes` in `listen-update.json` and keeps the last 20. The card on
  Home shows everything newer than the build in use; after an update, however it was installed, the
  card says "Listen was updated" with that build's changes until it is closed.
- **Forcing**: put a build number in `.github/minimum-build`. Phones on an older build then get the
  full-screen "Update required" page. It is `0` normally; use it when old builds stop working.
- Builds from before this (to 2026-12-24) compare the release's `target_commitish` with their own commit
  and take the first `.apk` with their processor's name, so `publish-latest.sh` keeps both true.
- The repo must be public: a phone has no GitHub login. Local and branch builds never update.
- The release is filled as a draft and swapped in, so it is not missing while CI publishes.
- Code: `composeApp/src/androidMain/.../update/ForkUpdater.kt`, `update/ForkUpdateManifest.kt`,
  `.github/scripts/publish-latest.sh`.

## Building

- **CI**: every push to `main` runs `.github/workflows/build-apk.yml` and replaces the `latest`
  pre-release with fresh APKs (`arm64-v8a` for most phones, `armeabi-v7a` for 32-bit TVs, `universal` for
  anything). It can also be
  started by hand from the Actions tab.
  Permanent download links (always the newest build):
  `https://github.com/behradmoeini/simpmusic-dark/releases/download/latest/simpmusic-dark-arm64-v8a.apk`
  and `.../simpmusic-dark-universal.apk`.
- **Local**: `./gradlew :androidApp:assembleDebug` with JDK 21 and `ANDROID_HOME` set; output lands in
  `androidApp/build/outputs/apk/debug/`. On Windows `build-apk.ps1` does the same.

The build is the FOSS variant (`-PisFullBuild=false`): no Sentry, no Google services.

## iPhone app (2026-12-24)

Upstream finished an iPhone app in December 2026, and Listen has it too, on the branch `listen-ios`:
upstream `dev` merged in, with Listen's own features on top.

- **What had to change**: Listen's own code used things only Android and the Desktop have (files,
  network connections, XML, dates, zip, locks). It now goes through small helpers every platform has,
  in `composeApp/src/commonMain/.../compat/`: `ListenFiles`, `ListenHttp`, `Xml`, `SyncMap`, `locked`,
  and `extension/ListenTime.kt`. New shared code uses these, never `java.*`.
  - `@Synchronized` does nothing on iPhone, so shared code wraps the body in `locked(this) { }`.
  - Podcast, audiobook and catalogue requests now go through the app's own network settings (proxy,
    Secure DNS, "downloaded music only"), on every platform.
- **Name and icon**: the Xcode project is `iosApp/SimpMusic.xcodeproj` (file names kept, so upstream
  merges stay easy). The app is called Listen, its id is `io.github.behradmoeini.listen`, and it carries
  Listen's icon. Upstream's alternate icons are not bundled.
- **What the iPhone app leaves out**: it cannot update itself (Apple does not allow it), so there is no
  update row. It shows the list of changes once after a new version is opened (`ForkUpdate.ios.kt`,
  from `.github/whats-new.md` at build time). There is no voice search button (the keyboard has its
  own) and it never acts as the TV side of "sign in with your phone".
- **Plain http is allowed** on iPhone too (`NSAllowsArbitraryLoads` in `iosApp/SimpMusic/Info.plist`),
  for the same reason as on Android: some podcast and audiobook feeds and their audio have no https.
- **Removed from upstream**: the Help & feedback links to the original app's community, and the
  check of the original app's blog.
- **Building**: `python3 scripts/build-ios-framework.py` builds the shared framework (JDK 21), then
  Xcode builds `iosApp`. Gradle only knows about iPhone with `-PenableIos=true`, so Android and Desktop
  builds are untouched. CI does not build the iPhone app: that needs a macOS runner (see below).
- **Episodes and audiobook parts on iPhone** (`core/data/src/iosMain`): upstream's iPhone player reads only
  YouTube's AAC through its own engine and cache, and names cache and download files after the id. An
  episode's id carries its whole address (far too long for a file name) and its file is mostly MP3. So:
  - `AvPlayerAdapter.openSource` hands an episode straight to AVPlayer (downloaded file first), and
    `IosAudioCache` answers "not here" for every episode id.
  - A downloaded episode is `downloads/episode-<key>.<its own ending>` (`audioDownloadPath`), because
    AVPlayer tells the format of a local file by its ending.
  - `SharedMediaPlayerHandler` (iOS) got the same hooks as the Android and Desktop handlers: the place
    is remembered (`SpokenWord`), the episode starts where it was left, skips are 15 s back and 30 s on,
    and radio, SponsorBlock, play counts and analytics are skipped.
  - The same three rules the other players have: a song that cannot be played is skipped (three in a
    row stop the queue), a song the usual place refuses twice comes from the backup source
    (`BackupAudio`, handed to AVPlayer as one file), and an episode shows 15 s back and 30 s on on the
    Lock Screen in place of Previous and Next (`SystemMediaBridge.ios.kt`).
- **Running it** (`.github/workflows/ios-check.yml`, Listen's own, for the `listen-ios` branch): GitHub's
  free Mac runner builds the simulator app, installs it in an iPhone simulator and follows
  `.github/ios-check/steps.txt` (wait, shot, labels, tap, taptext, text, skiptips, stop, launch...),
  keeping screenshots, every screen's labels and the app's own log as the `ios-check` artifact. The
  steps are carried out by Apple's UI test runner (`.github/ios-check/driver/`, its project generated
  on the runner with xcodegen), so no outside tap tool is needed. The built app is cached by the tree
  it came from, so a change to the steps alone takes about ten minutes; a code change about thirty.
  Three things to know when reading a run: the runner's newest phone has two screens and a plain
  screenshot cannot choose between them, so the check picks an ordinary iPhone; the first-run tips
  cover the whole screen, so `skiptips` comes before a tap on a new page; and the usual song source
  refuses GitHub's network, so songs there are skipped or come from the backup source, which is the
  app working as written, while episodes and books play directly.
  Still upstream's behaviour on iPhone, not Listen's: AAC only (no Opus fallback).

## Signing

Local and CI builds sign with the same key, so a new APK installs over the old one and keeps the
library. The key lives outside the repo, on the owner's Windows computer (`simpmusic-dark.jks` plus
`simpmusic-dark.env`), and in the repo secrets `APK_KEYSTORE_BASE64`, `APK_KEYSTORE_PASSWORD`,
`APK_KEY_ALIAS`, `APK_KEY_PASSWORD`. Back up the two local files: losing the key means the next APK
cannot update the installed app without uninstalling it first.

## Pulling upstream updates

```bash
git fetch upstream --tags
git merge v2.6.0   # or whichever upstream tag
git submodule update --init
```

Upstream's own workflows were removed on purpose (one of them builds on macOS runners); check that a
merge does not bring them back.

## MCP server: music from a chat client

`mcpServer/` is a standalone program that lets Claude (or any MCP client) play YouTube Music on the
user's computer, with no SimpMusic app installed. It reuses core's `kotlinYtmusicScraper` for
search, radio (`YouTube.next`) and stream extraction (`YouTube.player`, the same tiers as the app),
picks Opus 251, then AAC 140, and plays the URL in an `mpv` process driven over its JSON IPC
(two connections: commands and events). The protocol is MCP over stdio, written by hand (JSON-RPC
2.0 with kotlinx.serialization: initialize, ping, tools/list, tools/call). Real stdout is kept for
the protocol and System.out is pointed at stderr, so core's logger cannot corrupt it.

It has to run locally: googlevideo URLs are tied to the IP that resolved them. Users need Java 21+
and mpv. CI builds `:mcpServer:distZip` and attaches `simpmusic-mcp.zip` to the `latest` release.
Setup and tools: `mcpServer/README.md`.

#### Four sources, a fresh draw on every open (2026-12-16)

The list used to be the same for weeks: one fixed pipeline, one fixed sort, a daily cache, and no
memory of what had already been shown. Now `PodcastRecommender` gathers a daily pool
(`podcast_for_you_pool`) from four sources, each giving its reason under its cards:

- **LIKE**: the genre match above, but only a rotating few of the searches and charts each day.
- **TOPIC**: words and two-word phrases from the titles of played episodes (`PodcastSignals.topics`:
  recency-weighted, show names and stopwords dropped, a theme heard in one show only halved), run
  as Apple episode searches (`OpenPodcastDirectory.appleEpisodes`, `entity=podcastEpisode`).
- **AI**: the provider in Settings › AI (`PodcastAi`, one OpenAI-style `/chat/completions` POST,
  once a day) proposes searches, two thirds close to the taste and a third beside it; they are run
  against the catalogue, so it cannot invent a show. Nothing is sent without a key.
- **EXPLORE**: two genres the listener does not listen to, at a low weight.

Every open of the page draws from the pool again (`PodcastSignals.pickShows`/`pickEpisodes`:
Gumbel-top-k by score, at most half the row from one source, four per reason, two episodes per
show, newer episodes ahead). What was shown is counted in `podcast_seen` and loses ×0.6 per recent
showing (10-day half-life, never below 0.05), so whatever was left alone sinks. The refresh button
beside "Podcasts for you" gathers a new pool with other draws (`podcast_refresh_count`).
