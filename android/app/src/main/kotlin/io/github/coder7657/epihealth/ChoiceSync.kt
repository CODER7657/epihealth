package io.github.coder7657.epihealth

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal class SyncLink(
    val code: SyncCode,
    val madeHere: Boolean,
    val edits: Map<Choice, Boolean> = emptyMap(),
)

internal class SyncStorage(
    context: Context,
) {
    private val file = File(context.noBackupFilesDir, "shared-choices")
    private val next = File(context.noBackupFilesDir, "shared-choices.new")

    fun read(): SyncLink? =
        try {
            val lines = file.readText().lines()
            val code = SyncCode.read(lines.first())
            val madeHere = lines.getOrNull(1)?.toBooleanStrictOrNull()
            val values = lines.getOrNull(2)
            if (code == null || madeHere == null || values?.length != Choice.entries.size) {
                null
            } else {
                SyncLink(
                    code,
                    madeHere,
                    Choice.entries
                        .mapNotNull { choice ->
                            when (values[choice.ordinal]) {
                                '1' -> choice to true
                                '0' -> choice to false
                                else -> null
                            }
                        }.toMap(),
                )
            }
        } catch (_: IOException) {
            null
        }

    fun write(link: SyncLink?) {
        if (link == null) {
            next.delete()
            if (!file.delete() && file.exists()) throw IOException("Not deleted")
            return
        }
        val values =
            Choice.entries.joinToString("") {
                when (link.edits[it]) {
                    true -> "1"
                    false -> "0"
                    null -> "-"
                }
            }
        // All of the new file or all of the old one, also when the phone stops in between.
        FileOutputStream(next).use {
            it.write("${link.code.grouped}\n${link.madeHere}\n$values".encodeToByteArray())
            it.fd.sync()
        }
        Files.move(next.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }
}

/** Called on the main thread. Only one exchange can change the local choices at a time. */
internal class ChoiceSync(
    private val choices: Choices,
    private val storage: SyncStorage,
    private val server: SyncServer,
    private val scope: CoroutineScope,
    private val onApplied: () -> Unit = {},
) {
    private var link by mutableStateOf(storage.read())
    val isLinked get() = link != null
    val shownCode get() = link?.takeIf { it.madeHere }?.code
    var message by mutableStateOf<Int?>(null)
        private set
    var isBusy by mutableStateOf(false)
        private set

    /** Lasts while the phone is turned. It is a code, so never part of the saved screen state. */
    var typed by mutableStateOf("")

    private var shared: SharedChoices? = null
    private var edits = link?.edits.orEmpty()
    private var foreground = false
    private var needsRead = false
    private var work: Job? = null
    private var retry: Job? = null

    init {
        if (edits.isNotEmpty()) choices.applySync(choices.forSync().with(edits))
        choices.onSyncChange = ::changed
        choices.beforeDelete = ::forgetAll
    }

    fun opened() {
        foreground = true
        needsRead = isLinked
        // Opening the app is a new chance, so nothing waits for the next retry.
        retry?.cancel()
        retry = null
        pump()
    }

    fun closed() {
        foreground = false
    }

    fun make() = connect(null)

    fun join(input: String) {
        val code = SyncCode.read(input)
        if (code == null) message = R.string.sync_bad_code else connect(code)
    }

    private fun connect(code: SyncCode?) {
        if (isLinked || isBusy) return
        edits = emptyMap()
        runExchange {
            val reply = if (code == null) server.create(choices.forSync()) else server.read(code)
            if (reply is SyncReply.State) {
                val key = code ?: reply.code
                if (key != null && save(SyncLink(key, code == null, edits))) {
                    typed = ""
                    accept(reply.shared)
                } else if (key == null) {
                    message = R.string.sync_broken
                }
            } else {
                // Making a code has no code to miss: a 404 there means the server can't share.
                val missing = if (code == null) R.string.sync_unavailable else R.string.sync_no_code
                message = failureWords(reply, missing, R.string.sync_offline_setup)
            }
        }
    }

    fun stop() = forget(R.string.sync_stopped)

    /** "Delete my choices": the code goes too. Nothing is said about sharing that never started. */
    private fun forgetAll() {
        if (isLinked) stop() else forget(null)
    }

    fun deleteShared() {
        val active = link ?: return
        // A PUT already sent can only update an existing record. DELETE can't be undone by it.
        cancelExchange()
        runExchange {
            when (val reply = server.delete(active.code)) {
                SyncReply.Deleted -> {
                    forget(R.string.sync_deleted)
                }

                SyncReply.Failure.MISSING -> {
                    forget(R.string.sync_gone)
                }

                else -> {
                    message = failureWords(reply, R.string.sync_gone, R.string.sync_offline_delete)
                    waitToRetry(reply)
                }
            }
        }
    }

    private fun changed(
        choice: Choice,
        value: Boolean,
    ) {
        if (!isLinked && !isBusy) return
        edits = edits + (choice to value)
        link?.let { save(SyncLink(it.code, it.madeHere, edits)) }
        pump()
    }

    private fun pump() {
        val active = link ?: return
        if (!foreground || isBusy || retry != null || (!needsRead && edits.isEmpty())) return
        runExchange {
            // Limit repeated conflicts before yielding to the normal retry delay.
            repeat(4) {
                val base = shared
                val sent = if (needsRead || base == null) emptyMap() else edits
                val reply =
                    if (sent.isEmpty() || base == null) {
                        needsRead = false
                        server.read(active.code)
                    } else {
                        server.update(active.code, base.version, base.choices.with(sent))
                    }
                when (reply) {
                    is SyncReply.State -> {
                        if (!reply.conflict && sent.isNotEmpty()) {
                            edits = edits.filter { (key, value) -> sent[key] != value }
                        }
                        accept(reply.shared)
                        save(SyncLink(active.code, active.madeHere, edits))
                    }

                    SyncReply.Failure.MISSING -> {
                        forget(R.string.sync_gone)
                        return@runExchange
                    }

                    else -> {
                        needsRead = true
                        message = failureWords(reply, R.string.sync_gone, null)
                        waitToRetry(reply)
                        return@runExchange
                    }
                }
                if (!foreground || (!needsRead && edits.isEmpty())) return@runExchange
            }
            waitToRetry(SyncReply.Failure.OFFLINE)
        }
    }

    private fun accept(state: SharedChoices) {
        shared = state
        val next = state.choices.with(edits)
        if (next != choices.forSync()) {
            choices.applySync(next)
            onApplied()
        }
        message = null
    }

    private fun waitToRetry(reply: SyncReply) {
        retry =
            scope.launch {
                delay(if (reply == SyncReply.Failure.LIMITED) 600_000 else 60_000)
                retry = null
                pump()
            }
    }

    private fun forget(words: Int?) {
        cancelExchange()
        val isForgotten = save(null)
        typed = ""
        shared = null
        edits = emptyMap()
        needsRead = false
        message = if (isForgotten) words else R.string.sync_storage
    }

    private fun save(next: SyncLink?): Boolean =
        try {
            storage.write(next)
            link = next
            true
        } catch (_: IOException) {
            message = R.string.sync_storage
            false
        }

    private fun cancelExchange() {
        work?.cancel()
        work = null
        retry?.cancel()
        retry = null
        isBusy = false
    }

    private fun runExchange(run: suspend () -> Unit) {
        message = null
        isBusy = true
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                run()
                // A stopped exchange must leave any new exchange alone.
                if (work === coroutineContext[Job]) {
                    work = null
                    isBusy = false
                    pump()
                }
            }
        work = job
        job.start()
    }

    private fun failureWords(
        reply: SyncReply,
        missing: Int,
        offline: Int?,
    ): Int? =
        when (reply) {
            SyncReply.Failure.OFFLINE -> offline
            SyncReply.Failure.MISSING -> missing
            SyncReply.Failure.LIMITED -> R.string.sync_limited
            SyncReply.Failure.UNAVAILABLE -> R.string.sync_unavailable
            else -> R.string.sync_broken
        }
}
