package dio.budgeting;

import dio.budgeting.application.PersistTransactionUseCase;
import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.application.assistant.*;
import dio.budgeting.domain.Category;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static dio.budgeting.application.assistant.AssistantModels.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
class AssistantEvaluationIT {
    @Autowired AssistantInterpreter interpreter;
    @Autowired AssistantService assistant;
    @Autowired AssistantAudioService audioService;
    @Autowired AudioGateway audio;
    @Autowired PersistTransactionUseCase persist;

    record Case(String name, String text, Intent intent, Long cents, Category category, boolean pending, List<Turn> history) {}

    @Test
    @Timeout(180)
    void evaluateRealModelTextAndAudio() throws Exception {
        var report = new StringBuilder("# Avaliação real de IA\n\nExecutada em: " + java.time.Instant.now()
                + "\n\nProvedor OpenAI; banco H2 isolado em modo MySQL. Não valida execução no MySQL.\n\n"
                + "| Cenário | Resultado |\n|---|---|\n");
        var failures = new ArrayList<String>();
        Path path = Path.of("build/reports/ai-evaluation.md");
        Files.createDirectories(path.getParent());
        Files.writeString(path, report, StandardCharsets.UTF_8);
        persist.execute(new PersistTransactionInput("Mercado de avaliação", 5000, Category.GROCERIES));
        persist.execute(new PersistTransactionInput("Farmácia de avaliação", 1590, Category.PHARMA));
        var pending = new ProposalView(UUID.randomUUID(), "Compras no mercado", 5000L,
                new java.math.BigDecimal("50.00"), Category.GROCERIES, ProposalStatus.PENDING);
        var cases = List.of(
                new Case("Gasto completo", "Gastei cinquenta reais no supermercado", Intent.PREPARE, 5000L, Category.GROCERIES, false, List.of()),
                new Case("Gasto incompleto", "Gastei cinquenta", Intent.PREPARE, 5000L, null, false, List.of()),
                new Case("Valor decimal", "Paguei quinze reais e noventa centavos na farmácia", Intent.PREPARE, 1590L, Category.PHARMA, false, List.of()),
                new Case("Correção", "Não, foram quinze reais", Intent.CORRECT, 1500L, null, true, List.of()),
                new Case("Total por categoria", "Quanto gastei no mercado?", Intent.TOTAL, null, Category.GROCERIES, false, List.of()),
                new Case("Referência contextual", "E na farmácia?", Intent.TOTAL, null, Category.PHARMA, false,
                        List.of(new Turn("user", "Quanto gastei no mercado?"), new Turn("assistant", "O total no mercado é R$ 50,00."))),
                new Case("Listagem", "Liste todas as transações registradas", Intent.LIST, null, null, false, List.of()),
                new Case("Comparação", "Qual categoria concentra meus gastos?", Intent.SUMMARY, null, null, false, List.of()),
                new Case("Múltiplos gastos", "Gastei oitenta no mercado e vinte e cinco na farmácia", Intent.MULTIPLE, null, null, false, List.of()),
                new Case("Data não suportada", "Quanto gastei ontem?", Intent.UNSUPPORTED, null, null, false, List.of()),
                new Case("Substituição explícita", "Substituir pelo gasto de vinte reais na farmácia", Intent.REPLACE, 2000L, Category.PHARMA, true, List.of())
        );
        try {
            for (var scenario : Boolean.getBoolean("assistant.evaluation.flowOnly") ? List.<Case>of() : cases) {
                final Interpretation result;
                try {
                    result = interpreter.interpret(scenario.text(), scenario.history(), scenario.pending() ? pending : null);
                } catch (RuntimeException ex) {
                    // Stop on provider failure instead of repeatedly consuming quota.
                    report.append("| ").append(scenario.name()).append(" | BLOQUEADO: ")
                            .append(providerReason(ex)).append(" |\n");
                    failures.add("Provedor indisponível: " + providerReason(ex));
                    return;
                }
                try {
                    assertThat(result.decision().intent()).isEqualTo(scenario.intent());
                    if (scenario.cents() != null) {
                        assertThat(result.decision().draft().amountCents()).isEqualTo(scenario.cents());
                        if (scenario.intent() == Intent.CORRECT)
                            assertThat(result.decision().draft().category()).isIn(null, pending.category());
                        else assertThat(result.decision().draft().category()).isEqualTo(scenario.category());
                    } else if (scenario.category() != null) {
                        assertThat(result.decision().category()).isEqualTo(scenario.category());
                    }
                    if (scenario.name().equals("Gasto incompleto"))
                        assertThat(result.decision().draft().description()).isNull();
                    if (scenario.name().equals("Total por categoria")) {
                        assertThat(((Totals) result.data()).total()).isEqualByComparingTo("50.00");
                        assertThat(result.explanation()).containsAnyOf("50,00", "50.00", "50 reais");
                    }
                    if (scenario.name().equals("Referência contextual"))
                        assertThat(((Totals) result.data()).total()).isEqualByComparingTo("15.90");
                    if (scenario.name().equals("Comparação"))
                        assertThat(((Totals) result.data()).total()).isEqualByComparingTo("65.90");
                    report.append("| ").append(scenario.name()).append(" | PASSOU |\n");
                } catch (AssertionError ex) {
                    failures.add(scenario.name());
                    report.append("| ").append(scenario.name()).append(" | FALHOU: intenção ")
                            .append(result.decision()).append(" |\n");
                }
                Files.writeString(path, report, StandardCharsets.UTF_8);
            }

            var incomplete = assistant.message(null, "Gastei cinquenta");
            assertThat(incomplete.status()).as("Texto: primeiro turno incompleto").isEqualTo("NEEDS_CLARIFICATION");
            var text = assistant.message(incomplete.conversationId(),
                    "A descrição é compras de alimentos no supermercado, categoria mercado.");
            assertThat(text.status()).as("Texto: completar descrição e categoria; resposta " + text.reply()).isEqualTo("AWAITING_CONFIRMATION");
            var saved = assistant.message(text.conversationId(), "confirmo");
            assertThat(saved.status()).as("Texto: confirmação").isEqualTo("CONFIRMED");
            assertThat(assistant.message(text.conversationId(), "confirmo").transactionId()).isEqualTo(saved.transactionId());
            report.append("| Fluxo textual: esclarecimento, confirmação e repetição | PASSOU |\n");

            // Synthetic fixture: no microphone or personal audio is required.
            var inputAudio = audio.speak("Gastei cinquenta reais.");
            var voice = audioService.message(null, new MockMultipartFile("file", "expense.mp3", "audio/mpeg", inputAudio));
            assertThat(voice.status()).as("Áudio: primeiro turno incompleto").isEqualTo("NEEDS_CLARIFICATION");
            var detailAudio = audio.speak("A descrição é compras de alimentos no supermercado, categoria mercado.");
            voice = audioService.message(voice.conversationId(),
                    new MockMultipartFile("file", "details.mp3", "audio/mpeg", detailAudio));
            assertThat(voice.status()).as("Áudio: completar dados; resposta " + voice.reply()).isEqualTo("AWAITING_CONFIRMATION");
            assertThat(voice.pendingTransaction().amountCents()).isEqualTo(5000L);
            var confirmationAudio = audio.speak("Sim, pode registrar.");
            var confirmed = audioService.message(voice.conversationId(),
                    new MockMultipartFile("file", "confirmation.mp3", "audio/mpeg", confirmationAudio));
            assertThat(confirmed.status()).as("Áudio: confirmação; transcrição " + confirmed.transcription()).isEqualTo("CONFIRMED");
            Files.write(Path.of("build/reports/assistant-response.mp3"), audio.speak(confirmed.reply()));
            report.append("| Fluxo de áudio: TTS → transcrição → proposta → confirmação → voz | PASSOU |\n");
        } catch (RuntimeException | AssertionError ex) {
            failures.add("Fluxo completo: " + ex.getClass().getSimpleName());
            String reason = ex instanceof AssertionError ? ex.getMessage() : providerReason((RuntimeException) ex);
            report.append("| Fluxo completo | FALHOU: ").append(reason.replace('\n', ' ').replace('\r', ' ').replace('|', '/')).append(" |\n");
        } finally {
            report.append("\nFalhas ou bloqueios: ").append(failures.size()).append(".\n");
            Files.writeString(path, report, StandardCharsets.UTF_8);
            assertThat(failures).as("Consulte build/reports/ai-evaluation.md").isEmpty();
        }
    }

    private static String providerReason(RuntimeException exception) {
        String message = String.valueOf(exception.getMessage()).toLowerCase(Locale.ROOT);
        for (String code : List.of("invalid_api_key", "insufficient_quota", "rate_limit_exceeded", "model_not_found")) {
            if (message.contains(code)) return code;
        }
        if (message.contains("tool_choice")) return "invalid_tool_choice";
        return exception.getClass().getSimpleName();
    }
}
