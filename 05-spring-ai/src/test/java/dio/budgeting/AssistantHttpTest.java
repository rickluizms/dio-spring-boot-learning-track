package dio.budgeting;

import dio.budgeting.application.assistant.*;
import dio.budgeting.domain.Category;
import dio.budgeting.infrastructure.persistence.assistant.*;
import dio.budgeting.infrastructure.persistence.repository.TransactionEntityRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import static dio.budgeting.application.assistant.AssistantModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AssistantHttpTest {
    @LocalServerPort int port;
    @Autowired AssistantService service;
    @Autowired MessageRepository messages;
    @Autowired ConversationRepository conversations;
    @Autowired ProposalRepository proposals;
    @Autowired TransactionEntityRepository transactions;
    @MockitoBean AssistantInterpreter interpreter;
    @MockitoBean AudioGateway audio;

    @BeforeEach void clean() {
        messages.deleteAll(); conversations.deleteAll(); proposals.deleteAll(); transactions.deleteAll();
        when(interpreter.interpret(anyString(), anyList(), nullable(ProposalView.class))).thenReturn(
                new Interpretation(new Decision(Intent.PREPARE, new Draft("Mercado", 5000L, Category.GROCERIES), null, null), null, null));
    }
    private HttpResponse<String> post(String path, String contentType, byte[] body) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }
    @Test void textEndpointExposesConversationProposalAndValidation() throws Exception {
        var response = post("/assistant/messages", "application/json", """
                {"text":"Gastei cinquenta no mercado"}
                """.getBytes(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-Conversation-Id")).isPresent();
        assertThat(response.body()).contains("AWAITING_CONFIRMATION", "5000", "50.00");
        assertThat(transactions.count()).isZero();
        var invalid = post("/assistant/messages", "application/json", "{\"text\":\"\"}".getBytes(StandardCharsets.UTF_8));
        assertThat(invalid.statusCode()).isEqualTo(400);
    }
    @Test void legacyTtsFailureReturnsCommittedResultAndRetryNeverDuplicates() throws Exception {
        var first = service.message(null, "Gastei cinquenta no mercado");
        when(audio.transcribe(any())).thenReturn("Confirmo.");
        when(audio.speak(anyString())).thenThrow(new IllegalStateException("TTS offline"));
        var body = ("--boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\nfixture\r\n--boundary--\r\n").getBytes(StandardCharsets.UTF_8);
        var path = "/transactions/ai?conversationId=" + first.conversationId();
        var response = post(path, "multipart/form-data; boundary=boundary", body);
        assertThat(response.statusCode()).isEqualTo(502);
        assertThat(response.body()).contains("CONFIRMED", "Não foi possível gerar a voz", "transactionId");
        var second = post(path, "multipart/form-data; boundary=boundary", body);
        assertThat(second.statusCode()).isEqualTo(502);
        assertThat(transactions.count()).isEqualTo(1);
        verify(audio, times(2)).speak(anyString());
    }
    @Test void audioEndpointReturnsTranscriptionAndLegacyReturnsMp3() throws Exception {
        when(audio.transcribe(any())).thenReturn("Gastei cinquenta no mercado");
        when(audio.speak(anyString())).thenReturn(new byte[]{73, 68, 51});
        var body = ("--boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.mp3\"\r\n"
                + "Content-Type: audio/mpeg\r\n\r\nfixture\r\n--boundary--\r\n").getBytes(StandardCharsets.UTF_8);
        var response = post("/assistant/audio", "multipart/form-data; boundary=boundary", body);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("transcription", "Gastei cinquenta no mercado", "AWAITING_CONFIRMATION");
        var legacy = post("/transactions/ai", "multipart/form-data; boundary=boundary", body);
        assertThat(legacy.statusCode()).isEqualTo(200);
        assertThat(legacy.headers().firstValue("Content-Type").orElse("")).contains("audio/mp3");
        assertThat(transactions.count()).isZero();
    }
}
