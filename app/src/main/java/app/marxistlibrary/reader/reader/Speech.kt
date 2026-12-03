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

// Keep the current paragraph when the user pauses. Android owns voice synthesis.
class Speech(
    context: Context, private val onAnchor: (String) -> Unit,
    private val load: (SpeechCursor?, (SpeechBatch?) -> Unit) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var closed = false
    private var sequence = 0
    private var rate = 1f
    private var paragraphs = emptyList<SpokenText>()
    private var index = 0
    private var nextBatch: SpeechCursor? = null
    private var lastAnchor = ""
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
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) = advance(utteranceId, false)
            @Deprecated("Android may invoke either error callback")
            override fun onError(utteranceId: String) = advance(utteranceId, true)
            override fun onError(utteranceId: String, errorCode: Int) = advance(utteranceId, true)
        })
    }

    fun start() {
        if (!state.ready || state.loading || state.playing) return
        paragraphs = emptyList()
        index = 0
        nextBatch = null
        lastAnchor = ""
        state = state.copy(spoken = 0, problem = "")
        loadBatch(null, play = true)
    }

    fun pause() {
        sequence++
        engine.stop()
        updatePlayback(playing = false)
    }

    fun resume() {
        if (state.ready && !state.loading) playCurrent()
    }

    fun skip() {
        if (!state.canSkip) return
        val playing = state.playing
        pause()
        index++
        if (playing) playCurrent()
        else if (index >= paragraphs.size) loadBatch(nextBatch, play = false)
        else updatePlayback(playing = false)
    }

    fun rate(value: Int) {
        rate = value / 100f
        if (state.ready) engine.setSpeechRate(rate)
    }

    fun close() {
        closed = true
        pause()
        engine.shutdown()
    }

    private fun updatePlayback(playing: Boolean, loading: Boolean = false) {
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
        if (next.anchor != lastAnchor) {
            lastAnchor = next.anchor
            onAnchor(next.anchor)
        }
        if (engine.speak(next.text, TextToSpeech.QUEUE_FLUSH, null, token) == TextToSpeech.ERROR) {
            state = state.copy(playing = false, problem = "系统语音暂时无法朗读")
        }
    }

    private fun advance(id: String, error: Boolean) {
        main.post {
            if (closed || !state.playing || id != sequence.toString()) return@post
            if (error) {
                state = state.copy(playing = false, problem = "系统语音暂时无法朗读")
            } else {
                index++
                state = state.copy(spoken = state.spoken + 1)
                playCurrent()
            }
        }
    }
}
