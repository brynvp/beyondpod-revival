package com.wittrplayer.app.data.local.converter

import androidx.room.TypeConverter
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import com.wittrplayer.app.data.local.entity.EpisodeSortOrder
import com.wittrplayer.app.data.local.entity.NextEpisode
import com.wittrplayer.app.data.local.entity.OnEmptyAction
import com.wittrplayer.app.data.local.entity.PlayState
import com.wittrplayer.app.data.local.entity.PlaylistRuleMode

class Converters {

    // ── PlayState ────────────────────────────────────────────────────────────
    @TypeConverter
    fun fromPlayState(value: PlayState): String = value.name

    @TypeConverter
    fun toPlayState(value: String): PlayState = PlayState.valueOf(value)

    // ── DownloadStateEnum ────────────────────────────────────────────────────
    @TypeConverter
    fun fromDownloadStateEnum(value: DownloadStateEnum): String = value.name

    @TypeConverter
    fun toDownloadStateEnum(value: String): DownloadStateEnum = DownloadStateEnum.valueOf(value)

    // ── DownloadStrategy ─────────────────────────────────────────────────────
    @TypeConverter
    fun fromDownloadStrategy(value: DownloadStrategy): String = value.name

    @TypeConverter
    fun toDownloadStrategy(value: String): DownloadStrategy = DownloadStrategy.valueOf(value)

    // ── EpisodeSortOrder (nullable — FeedEntity.episodeSortOrder is nullable) ─
    @TypeConverter
    fun fromEpisodeSortOrder(value: EpisodeSortOrder?): String? = value?.name

    @TypeConverter
    fun toEpisodeSortOrder(value: String?): EpisodeSortOrder? =
        value?.let { EpisodeSortOrder.valueOf(it) }

    // ── EpisodeFilter (nullable, null = show all) ────────────────────────────
    @TypeConverter
    fun fromEpisodeFilter(value: EpisodeFilter?): String? = value?.name

    /** A name that this version does not know shows everything, as after a restore from a newer one. */
    @TypeConverter
    fun toEpisodeFilter(value: String?): EpisodeFilter? = EpisodeFilter.entries.firstOrNull { it.name == value }

    // ── NextEpisode (nullable, null = use global) ────────────────────────────
    @TypeConverter
    fun fromNextEpisode(value: NextEpisode?): Int? = value?.stored

    @TypeConverter
    fun toNextEpisode(value: Int?): NextEpisode? = NextEpisode.entries.firstOrNull { it.stored == value }

    // ── PlaylistRuleMode ─────────────────────────────────────────────────────
    @TypeConverter
    fun fromPlaylistRuleMode(value: PlaylistRuleMode): String = value.name

    @TypeConverter
    fun toPlaylistRuleMode(value: String): PlaylistRuleMode = PlaylistRuleMode.valueOf(value)

    // ── OnEmptyAction ────────────────────────────────────────────────────────
    @TypeConverter
    fun fromOnEmptyAction(value: OnEmptyAction): String = value.name

    @TypeConverter
    fun toOnEmptyAction(value: String): OnEmptyAction = OnEmptyAction.valueOf(value)
}
