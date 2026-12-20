package app.marxistlibrary.reader.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

data class SpeechState(
    val ready: Boolean = false,
    val localVoice: Boolean = false,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val spoken: Int = 0,
    val canContinue: Boolean = false,
    val canSkip: Boolean = false,
    val problem: String = ""
)

// Engines without timing markers get one natural sentence per utterance. Keep punctuation
// with the sentence, and never cut between the two UTF-16 units of a supplementary character.
internal fun speechSentenceEnd(text: String, start: Int): Int {
    val limit = minOf(text.length, start + 120)
    var end = start
    var clause = start
    while (end < limit) {
        val c = text[end++]
        if (c in "。！？!?；;" || (c == '.' && text.getOrNull(end)?.isWhitespace() == true)) {
            while (end < text.length && text[end] in "。！？!?…”’」』）】 ") end++
            return end
        }
        if (c in "，,、：: ") clause = end
    }
    if (end == text.length) return end
    if (clause > start + 40) return clause
    return if (text[end - 1].isHighSurrogate()) end - 1 else end
}

internal fun SpokenText.cue(from: Int, to: Int): SpeechCue? {
    if (block < 0 || from < 0 || to <= from || to > text.length) return null
    val start = if (from > 0 && text[from].isLowSurrogate()) from - 1 else from
    val end = if (text.getOrNull(to)?.isLowSurrogate() == true) to + 1 else to
    return SpeechCue(block, offset + start, offset + end)
}

class Speech(
    context: Context, private val onCue: (SpeechCue?) -> Unit,
    private val load: (SpeechCursor?, (SpeechBatch?) -> Unit) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var closed = false
    private var sequence = 0
    private var rate = 1f
    private var paragraphs = emptyList<SpokenText>()
    private var index = 0
    private var nextBatch: SpeechCursor? = null
    private var hasRangeTiming = false
    private var rangeReceived = false
    private var utteranceStart = 0
    private var utteranceEnd = 0
    private var resumeAt = 0
    var state by mutableStateOf(SpeechState())
        private set
    private val engine: TextToSpeech = TextToSpeech(context.applicationContext) { result ->
        main.post { if (!closed) initialize(result) }
    }

    private fun initialize(result: Int) {
        if (result != TextToSpeech.SUCCESS || engine.isLanguageAvailable(Locale.SIMPLIFIED_CHINESE) < 0) {
            state = state.copy(problem = "请在系统文字转语音设置中安装中文语音")
            return
        }
        engine.language = Locale.SIMPLIFIED_CHINESE
        val offline = engine.voices?.firstOrNull {
            it.locale.language == Locale.CHINESE.language && !it.isNetworkConnectionRequired &&
                "notInstalled" !in it.features.orEmpty()
        }
        if (offline != null) engine.voice = offline
        state = state.copy(ready = true, localVoice = engine.voice?.isNetworkConnectionRequired == false)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = highlight(utteranceId)
            override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) =
                highlight(utteranceId, start, end)
            override fun onStop(utteranceId: String, interrupted: Boolean) {
                main.post { if (active(utteranceId)) pause() }
            }
            override fun onDone(utteranceId: String) = advance(utteranceId, false)
            @Deprecated("Android may invoke either error callback")
            override fun onError(utteranceId: String) = advance(utteranceId, true)
            override fun onError(utteranceId: String, errorCode: Int) = advance(utteranceId, true)
        })
    }

    private fun active(id: String) = !closed && state.playing && !state.loading && id == sequence.toString()

    private fun highlight(id: String, start: Int? = null, end: Int? = null) {
        main.post {
            if (!active(id)) return@post
            val current = paragraphs[index]
            if (start == null || end == null) {
                // A delayed onStart must not move an already advancing engine back to the start.
                if (!rangeReceived && !hasRangeTiming) onCue(current.cue(utteranceStart, utteranceEnd))
            } else if (start >= 0 && start < end && end <= utteranceEnd - utteranceStart) {
                val cue = current.cue(utteranceStart + start, utteranceStart + end) ?: return@post
                hasRangeTiming = true
                rangeReceived = true
                resumeAt = cue.start - current.offset
                onCue(cue)
            }
        }
    }

    fun start(cursor: SpeechCursor? = null, selection: String? = null) {
        if (!state.ready || state.loading || state.playing) return
        paragraphs = emptyList()
        index = 0
        nextBatch = null
        resumeAt = 0
        state = state.copy(spoken = 0, problem = "")
        if (selection == null) loadBatch(cursor, play = true)
        else {
            paragraphs = buildList {
                selection.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                    var offset = 0
                    while (offset < line.length) {
                        val end = speechSentenceEnd(line, offset)
                        add(SpokenText(line.substring(offset, end), -1, 0))
                        offset = end
                    }
                }
            }
            playCurrent()
        }
    }

    fun pause() {
        sequence++
        engine.stop()
        updatePlayback(playing = false)
    }

    fun resume() {
        if (state.ready && !state.loading && !state.playing) playCurrent()
    }

    fun skip() {
        if (!state.canSkip) return
        val playing = state.playing
        pause()
        onCue(null)
        resumeAt = 0
        index++
        if (playing) playCurrent()
        else if (index >= paragraphs.size) loadBatch(nextBatch, play = false)
        else updatePlayback(playing = false)
    }

    fun rate(value: Int) {
        rate = value / 100f
        if (state.ready) engine.setSpeechRate(rate)
    }

    fun stop() {
        pause()
        paragraphs = emptyList()
        nextBatch = null
        index = 0
        resumeAt = 0
        state = state.copy(spoken = 0, canContinue = false, canSkip = false, problem = "")
        onCue(null)
    }

    fun close() {
        closed = true
        stop()
        engine.shutdown()
    }

    private fun updatePlayback(playing: Boolean, loading: Boolean = false) {
        if (!playing && index >= paragraphs.size) onCue(null)
        state = state.copy(playing = playing, loading = loading,
            canContinue = index < paragraphs.size || nextBatch != null,
            canSkip = !loading && (index + 1 < paragraphs.size || nextBatch != null))
    }

    private fun loadBatch(cursor: SpeechCursor?, play: Boolean) {
        updatePlayback(playing = play, loading = true)
        val request = ++sequence
        load(cursor) { response ->
            if (closed || request != sequence) return@load
            if (response == null) {
                updatePlayback(playing = false)
                state = state.copy(problem = "暂时无法读取后续段落")
                return@load
            }
            paragraphs = response.chunks
            index = 0
            nextBatch = response.next
            if (paragraphs.isEmpty() && nextBatch != null) {
                loadBatch(nextBatch, play)
            } else if (play && paragraphs.isNotEmpty()) {
                playCurrent()
            } else {
                updatePlayback(playing = false)
                if (!state.canContinue && state.spoken == 0) state = state.copy(problem = "当前页没有可朗读的段落")
            }
        }
    }

    private fun playCurrent() {
        if (index >= paragraphs.size) {
            val next = nextBatch
            if (next != null) loadBatch(next, play = true) else updatePlayback(playing = false)
            return
        }
        val next = paragraphs[index]
        val token = (++sequence).toString()
        engine.setSpeechRate(rate)
        updatePlayback(playing = true)
        state = state.copy(problem = "")
        rangeReceived = false
        utteranceStart = resumeAt
        utteranceEnd = if (hasRangeTiming) next.text.length else speechSentenceEnd(next.text, utteranceStart)
        val text = next.text.substring(utteranceStart, utteranceEnd)
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, token) == TextToSpeech.ERROR) fail()
    }

    private fun fail() {
        onCue(null)
        state = state.copy(playing = false, problem = "系统语音暂时无法朗读")
    }

    private fun advance(id: String, error: Boolean) {
        main.post {
            if (!active(id)) return@post
            if (error) return@post fail()
            hasRangeTiming = rangeReceived
            if (utteranceEnd < paragraphs[index].text.length) {
                resumeAt = utteranceEnd
            } else {
                resumeAt = 0
                index++
                state = state.copy(spoken = state.spoken + 1)
            }
            playCurrent()
        }
    }
}
