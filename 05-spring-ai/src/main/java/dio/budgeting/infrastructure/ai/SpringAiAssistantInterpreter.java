package dio.budgeting.infrastructure.ai;

import dio.budgeting.application.assistant.*;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static dio.budgeting.application.assistant.AssistantModels.*;

@Component
public class SpringAiAssistantInterpreter implements AssistantInterpreter {
    private final ChatClient client;
    private final FinancialQueries queries;
    private final String system;

    public SpringAiAssistantInterpreter(ChatClient.Builder builder, FinancialQueries queries,
            @Value("classpath:prompts/system-message.st") Resource prompt) throws IOException {
        client = builder.build();
        this.queries = queries;
        system = prompt.getContentAsString(StandardCharsets.UTF_8);
    }
    @Override
    public Interpretation interpret(String text, List<Turn> history, ProposalView pending) {
        var tools = new AssistantTools(queries);
        List<Message> context = new ArrayList<>();
        context.add(new SystemMessage(system + "\nEstado autoritativo da proposta pendente: " + pending));
        for (var turn : history) {
            context.add("user".equals(turn.role()) ? new UserMessage(turn.text()) : new AssistantMessage(turn.text()));
        }
        context.add(new UserMessage(text));
        // Disable the model's recursive tool loop. The application executes at most one tool.
        String normalized = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        boolean newExpense = normalized.matches("(?s).*\\b(gastei|paguei|comprei|outro|outra|novo|nova)\\b.*");
        boolean complete = pending != null && new Draft(pending.description(), pending.amountCents(), pending.category()).complete();
        boolean canPrepare = pending == null || complete || newExpense;
        boolean canReplace = pending != null && normalized.matches("(?s).*\\b(substituir|substitua|substitui|trocar|troque|troca)\\b.*");
        var callbacks = Arrays.stream(ToolCallbacks.from(tools))
                .filter(callback -> switch (callback.getToolDefinition().name()) {
                    case "correct_proposal" -> pending != null;
                    case "replace_proposal" -> canReplace;
                    case "prepare_transaction" -> canPrepare;
                    default -> true;
                })
                .toList();
        var options = OpenAiChatOptions.builder().toolCallbacks(callbacks)
                .internalToolExecutionEnabled(false).toolChoice("required").parallelToolCalls(false)
                .maxTokens(600).build();
        var selected = client.prompt().messages(context).options(options).call().chatResponse();
        if (selected == null || !selected.hasToolCalls())
            return new Interpretation(new Decision(Intent.UNSUPPORTED, null, null, null), null, null);
        if (selected.getResult().getOutput().getToolCalls().size() != 1)
            throw new IllegalStateException("O modelo deve selecionar exatamente uma ferramenta.");
        var execution = ToolCallingManager.builder().build().executeToolCalls(new Prompt(context, options), selected);
        String explanation = null;
        if (tools.decision().intent() == Intent.LIST || tools.decision().intent() == Intent.TOTAL
                || tools.decision().intent() == Intent.SUMMARY) {
            var responseContext = new ArrayList<>(execution.conversationHistory());
            responseContext.add(new SystemMessage("A ferramenta já foi executada. Explique somente os resultados em reais. Não chame ferramentas novamente."));
            var answer = client.prompt().messages(responseContext).options(OpenAiChatOptions.builder()
                    .toolCallbacks(callbacks).internalToolExecutionEnabled(false).toolChoice("none")
                    .maxTokens(600).build()).call().chatResponse();
            if (answer == null || answer.hasToolCalls())
                throw new IllegalStateException("Resposta financeira inválida; nenhuma ferramenta adicional foi executada.");
            explanation = answer.getResult().getOutput().getText();
        }
        return new Interpretation(tools.decision(), explanation, tools.data());
    }
}
