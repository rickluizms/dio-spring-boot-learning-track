package dio.budgeting.infrastructure.http;

import dio.budgeting.application.ListTransactionsByCategoryUseCase;
import dio.budgeting.application.PersistTransactionUseCase;
import dio.budgeting.application.assistant.*;
import dio.budgeting.domain.Category;
import dio.budgeting.infrastructure.http.request.TransactionRequest;
import dio.budgeting.infrastructure.http.response.TransactionResponse;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;

@RestController
@RequestMapping("/transactions")
public class TransactionController {
    private final PersistTransactionUseCase persist;
    private final ListTransactionsByCategoryUseCase list;
    private final AssistantAudioService audio;
    public TransactionController(PersistTransactionUseCase persist, ListTransactionsByCategoryUseCase list,
                                 AssistantAudioService audio) {
        this.persist = persist; this.list = list; this.audio = audio;
    }
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionResponse createTransaction(@RequestBody TransactionRequest request) {
        return TransactionResponse.from(persist.execute(request.toInput()));
    }
    @GetMapping("/{category}")
    public List<TransactionResponse> readTransactions(@PathVariable Category category) {
        return list.execute(category).stream().map(TransactionResponse::from).toList();
    }
    @PostMapping(value = "/ai", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> transcribe(@RequestParam("file") MultipartFile file,
                                         @RequestParam(required = false) UUID conversationId) {
        var reply = audio.message(conversationId, file);
        if ("ERROR".equals(reply.status()))
            return ResponseEntity.status(502).header("X-Conversation-Id", reply.conversationId().toString()).body(reply);
        try {
            var speech = audio.speak(reply.reply());
            if (speech == null || speech.length == 0) throw new IllegalStateException("Áudio vazio");
            return ResponseEntity.ok().header("X-Conversation-Id", reply.conversationId().toString())
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("audio.mp3").build().toString())
                    .contentType(MediaType.parseMediaType("audio/mp3")).body(new ByteArrayResource(speech));
        } catch (RuntimeException ex) {
            // Financial commit already completed. Never replay the assistant to retry TTS.
            var fallback = new AssistantModels.Reply(reply.conversationId(),
                    reply.reply() + " Não foi possível gerar a voz; o resultado acima permanece válido.",
                    reply.status(), reply.pendingTransaction(), reply.transactionId(), reply.transcription(), reply.data());
            return ResponseEntity.status(502).header("X-Conversation-Id", reply.conversationId().toString()).body(fallback);
        }
    }
}
