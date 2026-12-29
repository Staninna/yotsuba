package dev.stan.yotsuba.domain.model

import dev.stan.yotsuba.domain.text.Urls
import kotlinx.serialization.Serializable

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class CatalogLayout { COMFORTABLE, COMPACT, LIST }
enum class MediaAutoplay { ALWAYS, UNMETERED_ONLY, NEVER }
enum class HistoryRetention { FOREVER, DAYS_30, DAYS_7 }

/** What a tap on a `>>123` quotelink does; a long-press does the other one. */
enum class QuoteTapAction { POPOVER, JUMP }

/** How far one double-tap on a video's left or right edge jumps. */
enum class SeekStep(val seconds: Int) {
    FIVE(5),
    TEN(10),
    FIFTEEN(15),
    THIRTY(30),
}

/** What a swipe to the left does in the viewer. To the right is always one step back. */
enum class SwipeLeft { REPLIES, BACK }

/** Which files of the vault stay on the phone once Nextcloud has them. */
enum class KeepOnPhone { EVERYTHING, RECENT, UP_TO_SIZE, AS_LITTLE }

/** Post text size, as a multiplier on the theme's base sizes. */
enum class FontSize(val scale: Float) {
    SMALL(0.875f),
    DEFAULT(1f),
    LARGE(1.15f),
    EXTRA_LARGE(1.3f),
}

/** Post text line height, in em so it tracks whichever [FontSize] is set. */
enum class LineSpacing(val em: Float) {
    COMPACT(1.25f),
    DEFAULT(1.45f),
    RELAXED(1.7f),
}

/** How a post's time reads. */
enum class TimestampMode { RELATIVE, ABSOLUTE, BOTH }

/** Whose clock an absolute time uses: the phone's, or 4chan's (US Eastern). */
enum class TimestampZone { LOCAL, BOARD }

/**
 * Persisted as one JSON blob. Every field needs a default: the serializer coerces missing
 * keys and unknown enum names to it, which is how old installs survive new fields. Fields
 * 2.x had and 3.0 dropped are ignored on read and gone after the next write.
 */
@Serializable
data class Settings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    /** In the dark theme, paint backgrounds and surfaces true black for OLED screens. */
    val pureBlack: Boolean = false,
    /** Turn off transitions and list animations regardless of the system animator scale. */
    val reduceMotion: Boolean = false,

    /** In the order the Browse tabs show them. */
    val favouriteBoards: Set<String> = emptySet(),
    /** The only board-visibility state: a board is shown unless its code is in here. */
    val hiddenBoards: Set<String> = emptySet(),
    val catalogLayout: CatalogLayout = CatalogLayout.COMFORTABLE,
    /** Keyed by board code; a board absent here sorts by bump order. */
    val catalogSorts: Map<String, CatalogSort> = emptyMap(),
    /** Blur catalog thumbnails until tapped. */
    val blurThumbnails: Boolean = false,
    /** Content filters, applied in order; the first match wins. */
    val filters: List<Filter> = emptyList(),

    /** Post text only; chrome and the settings screens follow the system size. */
    val fontSize: FontSize = FontSize.DEFAULT,
    val lineSpacing: LineSpacing = LineSpacing.DEFAULT,
    val timestampMode: TimestampMode = TimestampMode.RELATIVE,
    val timestampZone: TimestampZone = TimestampZone.LOCAL,
    val revealAllSpoilers: Boolean = false,
    /** Tint posts whose number ends in repeating digits. */
    val highlightGets: Boolean = false,
    /** Tap on a quotelink opens the preview stack or jumps to the post in place. */
    val quoteTap: QuoteTapAction = QuoteTapAction.POPOVER,
    val autoRefreshEnabled: Boolean = false,
    /**
     * In a watched thread with unread posts, fold everything between the OP and the read
     * mark into one "N earlier posts" row, so the thread opens at what is new.
     */
    val collapseReadPosts: Boolean = true,

    val mediaAutoplay: MediaAutoplay = MediaAutoplay.UNMETERED_ONLY,
    /**
     * Tapping a thumbnail in a thread shows the full image in place of it. Still images only;
     * videos, gifs and sound posts keep opening the viewer.
     */
    val inlineImageExpansion: Boolean = false,
    /** Hold the display awake while a video is playing in the viewer. */
    val keepScreenOnWhileWatching: Boolean = true,
    val doubleTapSeekEnabled: Boolean = true,
    val seekStep: SeekStep = SeekStep.TEN,
    val swipeLeft: SwipeLeft = SwipeLeft.REPLIES,
    /** Long-press a thumbnail or an open image to send it to the vault. */
    val holdToSave: Boolean = true,
    /** Prefer thumbnails and skip prefetching full media until it is opened. */
    val dataSaver: Boolean = false,
    /** How many media pages ahead of the open one the viewer fetches, 1 to 10. */
    val precacheCount: Int = 3,
    /** Only precache on an unmetered connection. */
    val precacheUnmeteredOnly: Boolean = true,

    /** How often watched threads are polled for new replies in the background. */
    val bookmarkRefreshMinutes: Int = 30,
    /** Post a notification when a watched thread gains replies. */
    val bookmarkNotifications: Boolean = true,
    /** Sort order of the Watched list. */
    val bookmarkSortOrder: BookmarkSortOrder = BookmarkSortOrder.UNREAD_FIRST,
    /** A post of the user's own puts its thread in the Watched list. */
    val watchWhereIPost: Boolean = true,
    val recordHistory: Boolean = true,
    val historyRetention: HistoryRetention = HistoryRetention.FOREVER,

    val confirmBeforeOpeningLinks: Boolean = true,
    val trustedDomains: Set<String> = emptySet(),
    /** Ask for the phone's own unlock (biometrics or PIN) before showing the app. */
    val appLock: Boolean = false,
    /**
     * How long the app may sit in the background before it locks again; 0 locks the moment
     * it leaves the screen. Only read while [appLock] is on.
     */
    val appLockDelaySeconds: Int = 0,

    /** Let the Nextcloud sync use a metered connection too. */
    val syncOnMobileData: Boolean = false,
    val keepOnPhone: KeepOnPhone = KeepOnPhone.EVERYTHING,
    /** For [KeepOnPhone.RECENT]: how long after it was saved or last opened a file stays. */
    val keepDays: Int = 30,
    /** For [KeepOnPhone.UP_TO_SIZE]: how much room the vault's files may take together. */
    val keepMegabytes: Int = 5 * 1024,
    /** Whatever [keepOnPhone] says, only videos leave. */
    val keepPictures: Boolean = false,
) {
    /** A link that opens without a question. */
    fun trusts(url: String): Boolean = !confirmBeforeOpeningLinks || Urls.domainOf(url) in trustedDomains
}
