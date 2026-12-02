package io.noetone.radio.data

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "episodes")
internal data class EpisodeRow(
    @PrimaryKey val id: String,
    val title: String,
    val description: String,
    val createdAtMs: Long,
    val languageTag: String = "it",
    val tags: String = "[]",
    val sources: String = "[]",
    val narratorVoice: String? = null,
    val hostVoice: String? = null,
)

@Entity(
    tableName = "chapters",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeRow::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("episodeId", "sortOrder")],
)
internal data class ChapterRow(
    @PrimaryKey val id: String,
    val episodeId: String,
    val sortOrder: Int,
    val title: String,
    val summary: String,
    val radioEligible: Boolean,
    val tags: String = "[]",
    val complexity: Int = 3,
    val calmness: Int = 3,
)

@Entity(tableName = "generation")
internal data class GenerationRow(
    @PrimaryKey val id: String,
    val text: String,
    val voiceId: String,
    val speed: Float,
    val pauseAfterMs: Int,
    val state: JobState = JobState.QUEUED,
    val attempt: String? = null,
    val audioPath: String? = null,
    val durationMs: Long = 0,
    val error: String? = null,
    @ColumnInfo(defaultValue = "'kokoro'") val engineKey: String = KOKORO_ENGINE,
)

@Entity(
    tableName = "segments",
    foreignKeys = [
        ForeignKey(
            entity = ChapterRow::class,
            parentColumns = ["id"],
            childColumns = ["chapterId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = GenerationRow::class,
            parentColumns = ["id"],
            childColumns = ["recipeId"],
        ),
    ],
    indices = [Index("chapterId", "sortOrder"), Index("recipeId")],
)
internal data class SegmentRow(
    @PrimaryKey val id: String,
    val chapterId: String,
    val sortOrder: Int,
    val recipeId: String,
)

@Entity(
    tableName = "transitions",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeRow::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = GenerationRow::class,
            parentColumns = ["id"],
            childColumns = ["recipeId"],
        ),
    ],
    indices = [Index("episodeId"), Index("recipeId")],
)
internal data class TransitionRow(
    @PrimaryKey val id: String,
    val episodeId: String,
    val fromChapterId: String?,
    val toChapterId: String?,
    val recipeId: String,
)

@Entity(
    tableName = "playback_positions",
    foreignKeys = [
        ForeignKey(
            entity = EpisodeRow::class,
            parentColumns = ["id"],
            childColumns = ["episodeId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = SegmentRow::class,
            parentColumns = ["id"],
            childColumns = ["segmentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("segmentId")],
)
internal data class PlaybackPositionRow(
    @PrimaryKey val episodeId: String,
    val segmentId: String,
    val positionMs: Long,
)

internal data class LibraryRow(
    val episodeId: String,
    val episodeTitle: String,
    val description: String,
    val languageTag: String,
    val chapterId: String?,
    val chapterTitle: String?,
    val chapterSummary: String?,
    val radioEligible: Boolean?,
    val tags: String?,
    val calmness: Int?,
    val complexity: Int?,
    val segmentId: String?,
    val segmentOrder: Int?,
    val text: String?,
    val voiceId: String?,
    val engineKey: String?,
    val state: JobState?,
    val audioPath: String?,
    val durationMs: Long?,
    val error: String?,
)

internal data class TransitionLibraryRow(
    val episodeId: String,
    val id: String,
    val fromChapterId: String?,
    val toChapterId: String?,
    val voiceId: String,
    val engineKey: String,
    val audioPath: String?,
    val durationMs: Long,
    val state: JobState,
    val pending: Boolean,
)

@Dao
internal interface RadioDao {
    @Query(
        """
        SELECT e.id AS episodeId, e.title AS episodeTitle, e.description, e.languageTag,
            c.id AS chapterId, c.title AS chapterTitle, c.summary AS chapterSummary,
            c.radioEligible, c.tags, c.calmness, c.complexity,
            s.id AS segmentId, s.sortOrder AS segmentOrder,
            g.text, g.voiceId, g.engineKey, g.state, g.audioPath, g.durationMs, g.error
        FROM episodes AS e
        LEFT JOIN chapters AS c ON c.episodeId = e.id
        LEFT JOIN segments AS s ON s.chapterId = c.id
        LEFT JOIN generation AS g ON g.id = s.recipeId
        ORDER BY e.createdAtMs DESC, e.id, c.sortOrder, c.id, s.sortOrder, s.id
        """,
    )
    fun observeLibrary(): Flow<List<LibraryRow>>

    @Query(
        """
        SELECT t.episodeId, t.id, t.fromChapterId, t.toChapterId,
            g.voiceId, g.engineKey, g.audioPath, g.durationMs, g.state,
            (t.fromChapterId IS NOT NULL AND source.id IS NULL)
            OR (t.toChapterId IS NOT NULL AND destination.id IS NULL) AS pending
        FROM transitions AS t
        INNER JOIN generation AS g ON g.id = t.recipeId
        LEFT JOIN chapters AS source ON source.id = t.fromChapterId
        LEFT JOIN chapters AS destination ON destination.id = t.toChapterId
        ORDER BY t.id
        """,
    )
    fun observeTransitions(): Flow<List<TransitionLibraryRow>>

    @Query("SELECT * FROM episodes WHERE id = :id")
    suspend fun episode(id: String): EpisodeRow?

    @Query("SELECT * FROM chapters WHERE episodeId = :episodeId ORDER BY sortOrder, id")
    suspend fun chapters(episodeId: String): List<ChapterRow>

    @Query("SELECT * FROM segments WHERE chapterId = :chapterId ORDER BY sortOrder, id")
    suspend fun segments(chapterId: String): List<SegmentRow>

    @Query("DELETE FROM chapters WHERE id = :id AND episodeId = :episodeId")
    suspend fun deleteChapter(episodeId: String, id: String): Int

    @Query("DELETE FROM transitions WHERE episodeId = :episodeId AND (fromChapterId = :chapterId OR toChapterId = :chapterId)")
    suspend fun deleteChapterTransitions(episodeId: String, chapterId: String)

    @Query("SELECT * FROM generation WHERE id = :id")
    suspend fun generation(id: String): GenerationRow?

    @Query(
        """
        DELETE FROM generation WHERE id = :id
        AND NOT EXISTS (SELECT 1 FROM segments WHERE recipeId = :id)
        AND NOT EXISTS (SELECT 1 FROM transitions WHERE recipeId = :id)
        """,
    )
    suspend fun deleteUnusedGeneration(id: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEpisode(episode: EpisodeRow)

    @Upsert
    suspend fun upsertEpisode(episode: EpisodeRow)

    @Upsert
    suspend fun upsertChapter(chapter: ChapterRow)

    @Upsert
    suspend fun upsertSegments(segments: List<SegmentRow>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGeneration(rows: List<GenerationRow>)

    @Query("SELECT * FROM transitions WHERE episodeId = :episodeId")
    suspend fun transitions(episodeId: String): List<TransitionRow>

    @Upsert
    suspend fun upsertTransitions(transitions: List<TransitionRow>)

    @Query("SELECT audioPath FROM generation WHERE id = :id AND state = 'READY'")
    suspend fun audioPath(id: String): String?

    @Query("SELECT audioPath FROM generation WHERE audioPath IS NOT NULL AND state = 'READY'")
    suspend fun readyAudioPaths(): List<String>

    @Query(
        """
        SELECT g.*
        FROM generation AS g
        INNER JOIN segments AS s ON s.recipeId = g.id
        INNER JOIN chapters AS c ON c.id = s.chapterId
        WHERE c.episodeId = :episodeId AND g.state = 'QUEUED' AND g.engineKey = :engineKey
        ORDER BY c.sortOrder, c.id, s.sortOrder, s.id
        LIMIT 1
        """,
    )
    suspend fun nextQueued(episodeId: String, engineKey: String): GenerationRow?

    @Query(
        """
        SELECT g.*
        FROM generation AS g
        INNER JOIN transitions AS t ON t.recipeId = g.id
        WHERE t.episodeId = :episodeId AND g.state = 'QUEUED' AND g.engineKey = :engineKey
        AND (t.fromChapterId IS NULL OR EXISTS (SELECT 1 FROM chapters WHERE id = t.fromChapterId))
        AND (t.toChapterId IS NULL OR EXISTS (SELECT 1 FROM chapters WHERE id = t.toChapterId))
        ORDER BY t.id
        LIMIT 1
        """,
    )
    suspend fun nextQueuedTransition(episodeId: String, engineKey: String): GenerationRow?

    @Query(
        """
        UPDATE generation
        SET state = 'RUNNING', attempt = :attempt, error = NULL
        WHERE id = :id AND state = 'QUEUED'
        """,
    )
    suspend fun claim(id: String, attempt: String): Int

    @Query(
        """
        UPDATE generation
        SET state = 'READY', attempt = NULL, audioPath = :audioPath, durationMs = :durationMs
        WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
        """,
    )
    suspend fun complete(id: String, attempt: String, audioPath: String, durationMs: Long): Int

    @Query(
        """
        UPDATE generation
        SET state = 'FAILED', attempt = NULL, error = :message
        WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
        """,
    )
    suspend fun fail(id: String, attempt: String, message: String)

    @Query(
        """
        UPDATE generation
        SET state = 'QUEUED', attempt = NULL
        WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
        """,
    )
    suspend fun release(id: String, attempt: String)

    @Query(
        """
        UPDATE generation
        SET state = CASE WHEN engineKey = 'kokoro' THEN 'QUEUED' ELSE 'FAILED' END,
            error = CASE WHEN engineKey = 'kokoro' THEN NULL ELSE :cloudFailureMessage END,
            attempt = NULL
        WHERE state = 'RUNNING'
        """,
    )
    suspend fun recoverInterrupted(cloudFailureMessage: String)

    @Query(
        """
        UPDATE generation
        SET state = 'QUEUED', error = NULL
        WHERE state = 'FAILED' AND engineKey = :engineKey AND id IN (
            SELECT s.recipeId FROM segments AS s
            INNER JOIN chapters AS c ON c.id = s.chapterId
            WHERE c.episodeId = :episodeId
            UNION
            SELECT t.recipeId FROM transitions AS t WHERE t.episodeId = :episodeId
        )
        """,
    )
    suspend fun retryFailed(episodeId: String, engineKey: String): Int

    @Query("SELECT * FROM playback_positions WHERE episodeId = :episodeId")
    suspend fun position(episodeId: String): PlaybackPositionRow?

    @Query("SELECT * FROM playback_positions")
    fun observePositions(): Flow<List<PlaybackPositionRow>>

    @Query("DELETE FROM playback_positions WHERE episodeId = :episodeId")
    suspend fun clearPosition(episodeId: String)

    @Query(
        """
        SELECT EXISTS (
            SELECT 1 FROM segments AS s
            INNER JOIN chapters AS c ON c.id = s.chapterId
            WHERE s.id = :segmentId AND c.episodeId = :episodeId
        )
        """,
    )
    suspend fun episodeContainsSegment(episodeId: String, segmentId: String): Boolean

    @Upsert
    suspend fun upsertPosition(position: PlaybackPositionRow)
}

@Database(
    entities = [
        EpisodeRow::class,
        ChapterRow::class,
        GenerationRow::class,
        SegmentRow::class,
        TransitionRow::class,
        PlaybackPositionRow::class,
    ],
    version = 2,
    exportSchema = true,
)
internal abstract class RadioDatabase : RoomDatabase() {
    abstract fun radioDao(): RadioDao
}
