package dio.budgeting;

import com.sun.net.httpserver.HttpServer;
import dio.budgeting.application.assistant.*;
import dio.budgeting.domain.Category;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import static dio.budgeting.application.assistant.AssistantModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Exercises the actual OpenAI adapter and native tool loop without an external API. */
@SpringBootTest
class AssistantToolCallingTest {
    static final AtomicInteger calls = new AtomicInteger();
    static final AtomicReference<String> function = new AtomicReference<>("prepare_transaction");
    static final AtomicReference<String> arguments = new AtomicReference<>(
            "{\"description\":\"Mercado\",\"amountCents\":5000,\"category\":\"GROCERIES\"}");
    static final AtomicReference<String> captured = new AtomicReference<>();
    static final AtomicBoolean repeatTool = new AtomicBoolean(false);
    static final HttpServer server = server();

    @Autowired AssistantInterpreter interpreter;
    @MockitoBean FinancialQueries queries;
    @MockitoBean AudioGateway audio;

    private static HttpServer server() {
        try {
            var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            http.createContext("/v1/chat/completions", exchange -> {
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                calls.incrementAndGet();
                captured.set(request);
                String message;
                String finish;
                if (request.contains("\"tool_call_id\"") && !repeatTool.get()) {
                    message = "{\"role\":\"assistant\",\"content\":\"O total registrado é R$ 15,90.\"}";
                    finish = "stop";
                } else {
                    String escaped = arguments.get().replace("\\", "\\\\").replace("\"", "\\\"");
                    message = "{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call_test\",\"type\":\"function\","
                            + "\"function\":{\"name\":\"" + function.get() + "\",\"arguments\":\"" + escaped + "\"}}]}";
                    finish = "tool_calls";
                }
                String json = "{\"id\":\"chatcmpl-test\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"gpt-4o-mini\","
                        + "\"choices\":[{\"index\":0,\"message\":" + message + ",\"finish_reason\":\"" + finish
                        + "\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
                byte[] body = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            http.start();
            return http;
        } catch (IOException ex) { throw new IllegalStateException(ex); }
    }
    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.ai.openai.base-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }
    @AfterAll static void stop() { server.stop(0); }

    @Test void actualOpenAiToolLoopProducesTypedProposalWithoutSaving() {
        calls.set(0);
        function.set("prepare_transaction");
        arguments.set("{\"description\":\"Mercado\",\"amountCents\":5000,\"category\":\"GROCERIES\"}");
        var interpreted = interpreter.interpret("Gastei cinquenta no mercado", List.of(), null);
        assertThat(interpreted.decision().intent()).isEqualTo(Intent.PREPARE);
        assertThat(interpreted.decision().draft().amountCents()).isEqualTo(5000L);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(captured.get()).contains("prepare_transaction").doesNotContain("persist-transaction");
        verifyNoInteractions(queries);
    }
    @Test void toolResultsAreReturnedToModelForExplanation() {
        calls.set(0);
        function.set("transaction_totals");
        arguments.set("{\"category\":\"PHARMA\"}");
        var totals = new Totals(1, new java.math.BigDecimal("15.90"),
                Map.of(Category.PHARMA, new java.math.BigDecimal("15.90")));
        when(queries.totals(Category.PHARMA)).thenReturn(totals);
        var interpreted = interpreter.interpret("E na farmácia?",
                List.of(new Turn("user", "Quanto gastei no mercado?"),
                        new Turn("assistant", "R$ 50,00.")), null);
        assertThat(interpreted.decision().intent()).isEqualTo(Intent.TOTAL);
        assertThat(interpreted.data()).isEqualTo(totals);
        assertThat(interpreted.explanation()).contains("15,90");
        assertThat(captured.get()).contains("15.90", "tool_call_id");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test void refusesRepeatedToolCallInsteadOfEnteringRecursiveLoop() {
        calls.set(0);
        function.set("transaction_totals");
        arguments.set("{\"category\":\"PHARMA\"}");
        when(queries.totals(Category.PHARMA)).thenReturn(
                new Totals(0, new java.math.BigDecimal("0.00"), Map.of()));
        repeatTool.set(true);
        try {
            assertThatThrownBy(() -> interpreter.interpret("Quanto gastei na farmácia?", List.of(), null))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(calls.get()).isEqualTo(2);
            verify(queries, times(1)).totals(Category.PHARMA);
        } finally {
            repeatTool.set(false);
        }
    }

    @Test void incompleteProposalConstrainsToolSelectionToCompletion() {
        calls.set(0);
        function.set("correct_proposal");
        arguments.set("{\"description\":\"Compras\",\"category\":\"GROCERIES\"}");
        var pending = new ProposalView(UUID.randomUUID(), null, 5000L,
                new java.math.BigDecimal("50.00"), null, ProposalStatus.PENDING);
        var result = interpreter.interpret("A descrição é compras, categoria mercado.", List.of(), pending);
        assertThat(result.decision().intent()).isEqualTo(Intent.CORRECT);
        assertThat(result.decision().draft().amountCents()).isNull();
        assertThat(captured.get()).doesNotContainPattern("\"name\"\\s*:\\s*\"prepare_transaction\"");
        assertThat(calls.get()).isEqualTo(1);
    }
}
