package dio.budgeting.infrastructure.http;

import dio.budgeting.application.assistant.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.UUID;
import static dio.budgeting.application.assistant.AssistantModels.*;

@RestController
@RequestMapping("/assistant")
public class AssistantController {
    private final AssistantService assistant;
    private final AssistantAudioService audio;
    public AssistantController(AssistantService assistant, AssistantAudioService audio) {
        this.assistant = assistant; this.audio = audio;
    }
    public record MessageRequest(UUID conversationId, String text) {}
    @PostMapping("/messages")
    public ResponseEntity<Reply> message(@RequestBody MessageRequest request) {
        return response(assistant.message(request.conversationId(), request.text()));
    }
    @PostMapping(value = "/audio", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Reply> audio(@RequestParam(required = false) UUID conversationId,
                                       @RequestParam("file") MultipartFile file) {
        return response(audio.message(conversationId, file));
    }
    private ResponseEntity<Reply> response(Reply reply) {
        return ResponseEntity.status("ERROR".equals(reply.status()) ? 502 : 200)
                .header("X-Conversation-Id", reply.conversationId().toString()).body(reply);
    }
}
