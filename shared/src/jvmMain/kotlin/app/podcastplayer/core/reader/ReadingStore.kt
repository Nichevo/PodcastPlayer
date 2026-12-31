package app.podcastplayer.core.reader

import app.podcastplayer.core.export.ExportManifest
import app.podcastplayer.core.sync.SyncFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Where you are in every book, on this device, and what it knows of the other one. [mine] is the shared file this device writes, [theirs] the one it reads. */
class ReadingStore(private val file: File, private val mine: String, private val theirs: String) {
    @Serializable data class Saved(val reading: ReadingFile = ReadingFile(), val pace: ReadingPace = ReadingPace(), val look: ReaderLook = ReaderLook(), /** What was last put in the shared file. */ val sent: String = "")

    private val state = MutableStateFlow(runCatching { SyncFiles.json.decodeFromString(Saved.serializer(), file.readText()) }.getOrElse {
        // It's kept: your marks are in it, and nothing is written over them.
        if (file.exists()) file.renameTo(File(file.path + ".broken-" + System.currentTimeMillis()))
        Saved()
    })
    val saved: StateFlow<Saved> = state
    private val _other = MutableStateFlow(ReadingFile())
    /** The other device's own file, as it was last seen. */
    val other: StateFlow<ReadingFile> = _other
    private var kept: Saved = state.value

    fun book(id: String): BookReading? = state.value.reading.books[id]

    /** Takes over how a book stands, from the reader. What came in from the other device meanwhile stays. */
    fun keep(id: String, r: BookReading, pace: ReadingPace) = state.update { s -> s.copy(reading = s.reading.copy(books = s.reading.books + (id to (s.reading.books[id]?.let { r.plus(it) } ?: r))), pace = pace) }

    fun look(l: ReaderLook) = state.update { it.copy(look = l) }

    /** Changes what this device says about the files. */
    fun edit(block: (ReadingFile) -> ReadingFile) = state.update { it.copy(reading = block(it.reading)) }

    /** Writes it down if anything changed. */
    @Synchronized fun save() {
        val now = state.value
        if (now == kept) return
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(SyncFiles.json.encodeToString(Saved.serializer(), now))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        kept = now
    }

    /** Takes the other device's news and gives it this one's, after [between]. */
    fun sync(read: (String) -> String?, write: (String, ByteArray) -> Unit, between: () -> Unit = {}) {
        ReadingFile.parse(read(theirs))?.let { o -> _other.value = o; state.update { it.copy(reading = it.reading.plus(o)) } }
        between()
        // Nothing to say is news too, once something was said.
        val text = state.value.let { s -> s.reading.takeIf { it != ReadingFile() || !s.sent.isNullOrEmpty() }?.toJson() }
        val hash = text?.let(ExportManifest::hash)
        if (hash != null && hash != state.value.sent) { write(mine, text.toByteArray()); state.update { it.copy(sent = hash) } }
        save()
    }
}
