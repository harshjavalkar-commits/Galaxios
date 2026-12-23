package com.watchbridge.workout

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/** Finished workouts, one file each, kept on the watch after the iPhone has them too. */
class WorkoutStore private constructor(context: Context) {

    companion object {
        private const val KEEP = 100
        private const val KEY_SYNCED = "synced"

        @Volatile private var instance: WorkoutStore? = null
        fun get(context: Context): WorkoutStore = instance ?: synchronized(this) {
            instance ?: WorkoutStore(context.applicationContext).also { instance = it }
        }
    }

    private val folder = File(context.filesDir, "workouts").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("workouts", Context.MODE_PRIVATE)

    /** Bumped when a workout or its map is added. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private fun file(id: Long) = File(folder, "$id.wb")
    private fun mapFile(id: Long) = File(folder, "$id.jpg")

    /** Newest first. */
    fun ids(): List<Long> =
        folder.list().orEmpty().filter { it.endsWith(".wb") }
            .mapNotNull { it.removeSuffix(".wb").toLongOrNull() }.sortedDescending()

    fun load(id: Long): Workout? = runCatching { WorkoutFormat.decode(file(id).readBytes()) }.getOrNull()

    fun bytes(id: Long): ByteArray? = runCatching { file(id).readBytes() }.getOrNull()

    @Synchronized
    fun save(workout: Workout) {
        val target = file(workout.start)
        val temporary = File(folder, "${target.name}.tmp")
        temporary.writeBytes(WorkoutFormat.encode(workout))
        temporary.renameTo(target)
        ids().drop(KEEP).filter { it in synced() }.forEach(::delete)
        _revision.update { it + 1 }
    }

    // --- The workout being recorded ------------------------------------------------------------

    private val draft = File(folder, "current.part")

    /** What there is of a running workout, in case the app is ended before it is saved. */
    @Synchronized
    fun saveDraft(workout: Workout) {
        val temporary = File(folder, "current.tmp")
        temporary.writeBytes(WorkoutFormat.encode(workout))
        temporary.renameTo(draft)
    }

    @Synchronized
    fun clearDraft() {
        draft.delete()
    }

    val hasDraft: Boolean get() = draft.exists()

    /** Keeps an interrupted workout as if it had been ended then. Null if there was none worth it. */
    @Synchronized
    fun recoverDraft(shortest: Int): Workout? {
        val found = runCatching { WorkoutFormat.decode(draft.readBytes()) }.getOrNull()
            ?.takeIf { it.active >= shortest && !file(it.start).exists() }
        if (found != null) save(found)
        draft.delete()
        return found
    }

    @Synchronized
    fun delete(id: Long) {
        file(id).delete()
        mapFile(id).delete()
        prefs.edit().putStringSet(KEY_SYNCED, synced().minus(id).map(Long::toString).toSet()).apply()
        _revision.update { it + 1 }
    }

    /** The iPhone draws the route on a real map and sends the picture back. */
    fun saveMap(id: Long, image: ByteArray) {
        if (!file(id).exists()) return
        mapFile(id).writeBytes(image)
        _revision.update { it + 1 }
    }

    fun map(id: Long): File? = mapFile(id).takeIf { it.exists() }

    private fun synced(): Set<Long> =
        prefs.getStringSet(KEY_SYNCED, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun isSynced(id: Long) = id in synced()

    fun forgetSynced() = prefs.edit().remove(KEY_SYNCED).apply()

    @Synchronized
    fun markSynced(id: Long) {
        prefs.edit().putStringSet(KEY_SYNCED, synced().plus(id).map(Long::toString).toSet()).apply()
        _revision.update { it + 1 }
    }

    /** Oldest first. */
    fun waiting(): List<Long> = synced().let { done -> ids().filterNot { it in done }.reversed() }
}
