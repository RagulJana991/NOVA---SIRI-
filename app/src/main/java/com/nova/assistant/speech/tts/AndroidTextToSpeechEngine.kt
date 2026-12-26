package com.nova.assistant.speech.tts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.core.content.ContextCompat
import com.nova.assistant.core.EngineStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real Android [TextToSpeech] implementation enforcing strict offline voice filtering.
 *
 * Privacy & safety guarantees:
 * - Zero INTERNET permission required.
 * - Never logs spoken text content.
 * - Rejects network-required voices and voices with missing local data.
 * - Drops stale callbacks from cancelled or superseded utterance IDs.
 * - Checks return values on setVoice, setSpeechRate, setPitch, and speak.
 */
class AndroidTextToSpeechEngine(
    context: Context
) : SpeechOutputEngine {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private var tts: TextToSpeech? = null
    private var voiceMap: Map<String, Voice> = emptyMap()
    private var listener: SpeechCallbackListener? = null
    private var timeoutRunnable: Runnable? = null
    private val initCompleted = AtomicBoolean(false)

    @Volatile
    private var activeUtteranceId: String? = null

    private val _initState = MutableStateFlow(TtsInitState.NOT_INITIALIZED)
    override val initState: StateFlow<TtsInitState> = _initState.asStateFlow()

    private val _engineName = MutableStateFlow("Unavailable")
    override val engineName: StateFlow<String> = _engineName.asStateFlow()

    private val _installedVoices = MutableStateFlow<List<VoiceDescriptor>>(emptyList())
    override val installedVoices: StateFlow<List<VoiceDescriptor>> = _installedVoices.asStateFlow()

    override val status: EngineStatus
        get() = when (_initState.value) {
            TtsInitState.READY -> EngineStatus.READY
            TtsInitState.UNAVAILABLE -> EngineStatus.UNAVAILABLE
            TtsInitState.ERROR, TtsInitState.TIMEOUT -> EngineStatus.ERROR
            else -> EngineStatus.NOT_CONFIGURED
        }

    override fun setListener(listener: SpeechCallbackListener?) {
        this.listener = listener
    }

    override fun initialize(timeoutMs: Long) {
        synchronized(lock) {
            if (_initState.value == TtsInitState.INITIALIZING || _initState.value == TtsInitState.READY) {
                return
            }
            initCompleted.set(false)
            _initState.value = TtsInitState.INITIALIZING
        }

        val timeoutTask = Runnable {
            if (initCompleted.compareAndSet(false, true)) {
                _initState.value = TtsInitState.TIMEOUT
                shutdownInternal()
                listener?.onInitTimeout()
            }
        }
        timeoutRunnable = timeoutTask
        mainHandler.postDelayed(timeoutTask, timeoutMs.coerceAtLeast(1_000L))

        try {
            val instance = TextToSpeech(appContext) { initStatus ->
                handleInitCallback(initStatus)
            }
            synchronized(lock) {
                tts = instance
                _engineName.value = instance.defaultEngine?.takeIf { it.isNotBlank() } ?: "Unavailable"
            }
        } catch (_: Throwable) {
            cancelTimeout()
            if (initCompleted.compareAndSet(false, true)) {
                _initState.value = TtsInitState.UNAVAILABLE
                listener?.onInitialized(
                    success = false,
                    engineName = "Unavailable",
                    voices = emptyList(),
                    error = "Failed to bind Android TextToSpeech service."
                )
            }
        }
    }

    private fun handleInitCallback(initStatus: Int) {
        cancelTimeout()
        if (!initCompleted.compareAndSet(false, true)) {
            return
        }

        val instance = synchronized(lock) { tts }
        if (initStatus != TextToSpeech.SUCCESS || instance == null) {
            _initState.value = TtsInitState.ERROR
            listener?.onInitialized(
                success = false,
                engineName = _engineName.value,
                voices = emptyList(),
                error = "TextToSpeech init failed (code=$initStatus)."
            )
            return
        }

        try {
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            instance.setAudioAttributes(audioAttrs)
            instance.setOnUtteranceProgressListener(createProgressListener())

            val resolvedEngine = instance.defaultEngine?.takeIf { it.isNotBlank() } ?: "Android TTS"
            _engineName.value = resolvedEngine

            val rawVoices = instance.voices ?: emptySet()
            val mapped = LinkedHashMap<String, Voice>(rawVoices.size)
            val descriptors = rawVoices.map { voice ->
                mapped[voice.name] = voice
                toDescriptor(voice)
            }
            synchronized(lock) {
                voiceMap = mapped
            }
            _installedVoices.value = descriptors
            _initState.value = TtsInitState.READY
            listener?.onInitialized(
                success = true,
                engineName = resolvedEngine,
                voices = descriptors
            )
        } catch (_: Throwable) {
            _initState.value = TtsInitState.ERROR
            listener?.onInitialized(
                success = false,
                engineName = _engineName.value,
                voices = emptyList(),
                error = "Failed to enumerate installed TTS voices."
            )
        }
    }

    override fun applyVoice(voice: VoiceDescriptor): Boolean {
        if (!voice.isOfflineEligible) return false
        val instance = synchronized(lock) { tts } ?: return false
        val androidVoice = synchronized(lock) { voiceMap[voice.name] } ?: return false
        return try {
            val rc = instance.setVoice(androidVoice)
            if (rc != TextToSpeech.SUCCESS) {
                false
            } else {
                // Verify the requested voice was actually applied by the engine.
                val appliedName = instance.voice?.name
                appliedName == null || appliedName == voice.name
            }
        } catch (_: Throwable) {
            false
        }
    }

    override fun applySpeechRate(rate: Float): Boolean {
        val instance = synchronized(lock) { tts } ?: return false
        return try {
            instance.setSpeechRate(SpeechOutputConfig.clampRate(rate)) == TextToSpeech.SUCCESS
        } catch (_: Throwable) {
            false
        }
    }

    override fun applyPitch(pitch: Float): Boolean {
        val instance = synchronized(lock) { tts } ?: return false
        return try {
            instance.setPitch(SpeechOutputConfig.clampPitch(pitch)) == TextToSpeech.SUCCESS
        } catch (_: Throwable) {
            false
        }
    }

    override fun speak(text: String, utteranceId: String): Boolean {
        if (text.isBlank()) return false
        val instance = synchronized(lock) { tts } ?: return false
        if (_initState.value != TtsInitState.READY) return false

        activeUtteranceId = utteranceId
        return try {
            val rc = instance.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (rc != TextToSpeech.SUCCESS) {
                if (activeUtteranceId == utteranceId) activeUtteranceId = null
                false
            } else {
                true
            }
        } catch (_: Throwable) {
            if (activeUtteranceId == utteranceId) activeUtteranceId = null
            false
        }
    }

    override fun stop() {
        val instance = synchronized(lock) { tts } ?: return
        try {
            instance.stop()
        } catch (_: Throwable) {
            // Safe stop only.
        }
    }

    override fun shutdown() {
        cancelTimeout()
        activeUtteranceId = null
        shutdownInternal()
        _initState.value = TtsInitState.SHUT_DOWN
    }

    private fun shutdownInternal() {
        val instance = synchronized(lock) {
            val old = tts
            tts = null
            voiceMap = emptyMap()
            old
        }
        try {
            instance?.stop()
        } catch (_: Throwable) {
            // Safe cleanup.
        }
        try {
            instance?.shutdown()
        } catch (_: Throwable) {
            // Safe cleanup.
        }
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    private fun createProgressListener(): UtteranceProgressListener =
        object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == null || utteranceId != activeUtteranceId) return
                listener?.onUtteranceStarted(utteranceId)
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == null || utteranceId != activeUtteranceId) return
                activeUtteranceId = null
                listener?.onUtteranceCompleted(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId == null || utteranceId != activeUtteranceId) return
                activeUtteranceId = null
                listener?.onUtteranceStopped(utteranceId, interrupted)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == null || utteranceId != activeUtteranceId) return
                activeUtteranceId = null
                listener?.onUtteranceError(utteranceId, "TTS playback error")
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == null || utteranceId != activeUtteranceId) return
                activeUtteranceId = null
                listener?.onUtteranceError(utteranceId, "TTS playback error (code=$errorCode)")
            }
        }

    private fun toDescriptor(voice: Voice): VoiceDescriptor {
        val features = voice.features ?: emptySet()
        val notInstalled = features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        val locale = voice.locale
        return VoiceDescriptor(
            name = voice.name,
            languageTag = locale?.toLanguageTag() ?: "und",
            languageCode = locale?.language ?: "",
            countryCode = locale?.country ?: "",
            quality = voice.quality,
            latency = voice.latency,
            isNetworkConnectionRequired = voice.isNetworkConnectionRequired,
            isInstalled = !notInstalled
        )
    }
}

/**
 * Real Android [AudioFocusController] handling transient audio focus loss
 * (incoming calls, media apps) and [AudioManager.ACTION_AUDIO_BECOMING_NOISY]
 * (headphone / Bluetooth disconnect) without READ_PHONE_STATE or BT permissions.
 */
class AndroidAudioFocusController(
    context: Context
) : AudioFocusController {

    private val appContext = context.applicationContext
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var focusRequest: AudioFocusRequest? = null
    private var noisyReceiver: BroadcastReceiver? = null

    override fun requestTransientFocus(onFocusLostOrInterrupted: (String) -> Unit): Boolean {
        val am = audioManager ?: return false
        abandonFocus()

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    onFocusLostOrInterrupted("Audio focus lost (code=$change)")
                }
            }
        }

        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(focusListener)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(true)
            .build()

        val result = try {
            am.requestAudioFocus(request)
        } catch (_: Throwable) {
            AudioManager.AUDIOFOCUS_REQUEST_FAILED
        }

        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            return false
        }

        focusRequest = request
        registerNoisyReceiver(onFocusLostOrInterrupted)
        return true
    }

    override fun abandonFocus() {
        unregisterNoisyReceiver()
        val req = focusRequest ?: return
        focusRequest = null
        try {
            audioManager?.abandonAudioFocusRequest(req)
        } catch (_: Throwable) {
            // Safe cleanup.
        }
    }

    private fun registerNoisyReceiver(onInterrupted: (String) -> Unit) {
        unregisterNoisyReceiver()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    onInterrupted("Audio output disconnected (headphones/Bluetooth)")
                }
            }
        }
        noisyReceiver = receiver
        try {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Throwable) {
            noisyReceiver = null
        }
    }

    private fun unregisterNoisyReceiver() {
        val receiver = noisyReceiver ?: return
        noisyReceiver = null
        try {
            appContext.unregisterReceiver(receiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered.
        }
    }
}
