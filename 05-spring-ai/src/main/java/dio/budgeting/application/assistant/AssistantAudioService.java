package dio.budgeting.application.assistant;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;
import static dio.budgeting.application.assistant.AssistantModels.*;

@Service
public class AssistantAudioService {
    private static final Set<String> EXTENSIONS = Set.of("wav", "mp3", "m4a", "mp4", "webm", "ogg", "flac", "mpeg", "mpga");
    private final AssistantService assistant;
    private final AudioGateway audio;
    public AssistantAudioService(AssistantService assistant, AudioGateway audio) {
        this.assistant = assistant; this.audio = audio;
    }
    public Reply message(UUID conversationId, MultipartFile file) {
        if (file == null || file.isEmpty()) throw new AssistantException(400, "Envie um arquivo de áudio não vazio.");
        if (file.getSize() > 10 * 1024 * 1024) throw new AssistantException(413, "O áudio deve ter no máximo 10 MB.");
        var name = Optional.ofNullable(file.getOriginalFilename()).orElse("");
        var extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (!EXTENSIONS.contains(extension)) throw new AssistantException(415, "Formato de áudio não suportado.");
        final String transcription;
        try {
            transcription = audio.transcribe(file.getResource());
        } catch (RuntimeException ex) {
            return assistant.failure(conversationId, "Não foi possível transcrever o áudio. Sua proposta foi preservada; tente novamente.");
        }
        if (transcription == null || transcription.isBlank())
            return assistant.failure(conversationId, "Não identifiquei fala no áudio. Sua proposta foi preservada.");
        return assistant.message(conversationId, transcription).withTranscription(transcription);
    }
    public byte[] speak(String text) { return audio.speak(text); }
}
