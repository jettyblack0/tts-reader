package app.readaloud

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * 휴대폰 자체 음성 엔진(구글·삼성 TTS)으로 문장 목록을 차례로 읽는 곳.
 * 화면이 꺼져도 TtsService(알림창의 "읽는 중")가 앱을 살려 두어 계속 읽는다.
 */
object TtsEngine {
    private var tts: TextToSpeech? = null
    @Volatile var ready = false
        private set
    private var list: List<String> = emptyList()
    @Volatile var index = 0
        private set
    @Volatile var playing = false
        private set
    private var gen = 0 // 새로 읽기 시작할 때마다 바뀜. 예전 문장의 "끝났다" 신호는 무시
    private var pendingStart = false
    private var rate = 1f
    private var pitch = 1f
    private var voiceName = ""

    /** 화면(웹)에 알려 줄 것: ("line", 몇 번째 문장) 또는 ("done", 0) */
    var listener: ((String, Int) -> Unit)? = null
    /** 알림창 갱신·서비스 종료용 */
    var onStateChange: (() -> Unit)? = null

    fun init(ctx: Context) {
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) { status ->
            synchronized(this) {
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    tts?.language = Locale.KOREAN
                    if (pendingStart) speakCurrent()
                }
            }
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) = advance(utteranceId)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = advance(utteranceId)
                override fun onError(utteranceId: String?, errorCode: Int) = advance(utteranceId)
            })
        }
    }

    /** 이 휴대폰에서 쓸 수 있는 한국어 목소리 목록 (JSON) */
    fun voicesJson(): String {
        val arr = JSONArray()
        val t = tts ?: return arr.toString()
        if (!ready) return arr.toString()
        try {
            t.voices
                ?.filter { it.locale.language == "ko" && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                ?.sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
                ?.forEach { v ->
                    arr.put(JSONObject().put("name", v.name).put("network", v.isNetworkConnectionRequired))
                }
        } catch (_: Exception) {}
        return arr.toString()
    }

    @Synchronized
    fun start(texts: List<String>, r: Float, p: Float, voice: String) {
        gen++
        list = texts
        index = 0
        rate = r
        pitch = p
        voiceName = voice
        playing = true
        tts?.stop()
        if (ready) speakCurrent() else pendingStart = true
    }

    @Synchronized
    fun stop() {
        gen++
        playing = false
        pendingStart = false
        tts?.stop()
        onStateChange?.invoke()
    }

    fun currentText(): String = list.getOrNull(index) ?: ""

    @Synchronized
    private fun speakCurrent() {
        val t = tts ?: return
        pendingStart = false
        if (!playing) return
        if (index >= list.size) {
            playing = false
            listener?.invoke("done", 0)
            onStateChange?.invoke()
            return
        }
        t.setSpeechRate(rate)
        t.setPitch(pitch)
        if (voiceName.isNotEmpty()) {
            try { t.voices?.firstOrNull { it.name == voiceName }?.let { t.voice = it } } catch (_: Exception) {}
        }
        listener?.invoke("line", index)
        onStateChange?.invoke()
        t.speak(list[index], TextToSpeech.QUEUE_FLUSH, null, "$gen:$index")
    }

    @Synchronized
    private fun advance(id: String?) {
        if (!playing || id == null) return
        val parts = id.split(":")
        if (parts.size != 2 || parts[0].toIntOrNull() != gen || parts[1].toIntOrNull() != index) return
        index++
        speakCurrent()
    }
}
