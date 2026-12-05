package dio.budgeting.infrastructure.ai;

import dio.budgeting.application.assistant.AudioGateway;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.audio.tts.TextToSpeechModel;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component
public class OpenAiAudioGateway implements AudioGateway {
    private final TranscriptionModel transcription;
    private final TextToSpeechModel speech;
    public OpenAiAudioGateway(TranscriptionModel transcription, TextToSpeechModel speech) {
        this.transcription = transcription; this.speech = speech;
    }
    public String transcribe(Resource audio) { return transcription.transcribe(audio); }
    public byte[] speak(String text) { return speech.call(text); }
}
