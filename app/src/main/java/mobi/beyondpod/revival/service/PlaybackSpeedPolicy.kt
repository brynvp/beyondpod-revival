package mobi.beyondpod.revival.service

/**
 * Which speed an episode plays at. The most specific setting wins:
 * the playlist it is played from, then its feed, then the global setting.
 */
object PlaybackSpeedPolicy {

    enum class Source { PLAYLIST, FEED, GLOBAL }

    /** [source] is where [speed] is set, and so where the speed button in the player stores a new one. */
    data class Choice(val speed: Float, val source: Source)

    /** Every speed the user can choose (§7.6). */
    val SPEEDS = listOf(0.5f, 0.6f, 0.7f, 0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)

    /** The steps of the speed button in the player. */
    private val BUTTON_SPEEDS = listOf(0.8f, 1f, 1.2f, 1.5f, 1.75f, 2f)

    private const val DEFAULT_SPEED = 1f

    /** Null means that the playlist, the feed or the user has not set a speed. */
    fun resolve(playlist: Float?, feed: Float?, global: Float?): Choice = when {
        playlist.isValid() -> Choice(playlist!!, Source.PLAYLIST)
        feed.isValid()     -> Choice(feed!!, Source.FEED)
        else               -> Choice(global?.takeIf { it.isValid() } ?: DEFAULT_SPEED, Source.GLOBAL)
    }

    /** The speed after [current] on the speed button: the next faster one, and from the fastest to the slowest. */
    fun nextOnButton(current: Float): Float = BUTTON_SPEEDS.firstOrNull { it > current + 0.01f } ?: BUTTON_SPEEDS.first()

    /** For example "1×" or "1.75×". */
    fun label(speed: Float): String = (if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()) + "×"

    /** The player throws for a speed of zero. */
    private fun Float?.isValid() = this != null && this in SPEEDS.first()..SPEEDS.last()
}
