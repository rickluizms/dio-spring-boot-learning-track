package dio.budgeting.infrastructure.ai;

import dio.budgeting.application.assistant.FinancialQueries;
import dio.budgeting.domain.Category;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import static dio.budgeting.application.assistant.AssistantModels.*;

/** Request-scoped tool set: selecting a draft NEVER writes financial transactions. */
public class AssistantTools {
    private final FinancialQueries queries;
    private Decision decision;
    private Object data;

    public AssistantTools(FinancialQueries queries) { this.queries = queries; }
    public Decision decision() { return decision; }
    public Object data() { return data; }

    @Tool(name = "prepare_transaction", description = "Prepara UM NOVO gasto, mesmo incompleto. Não grava. Valores em CENTAVOS; não invente campos ausentes.")
    public Object prepare(@ToolParam(required = false) String description,
                          @ToolParam(required = false, description = "Valor em centavos: 50 reais = 5000") Long amountCents,
                          @ToolParam(required = false) Category category) {
        return select(new Decision(Intent.PREPARE, new Draft(description, amountCents, category), null, null),
                "Proposta apenas interpretada. A aplicação pedirá os campos ausentes e confirmação antes de salvar.");
    }
    @Tool(name = "correct_proposal", description = "Completa ou corrige uma proposta pendente. Informe SOMENTE os campos explicitamente corrigidos; os demais devem ser null.")
    public Object correct(@ToolParam(required = false) String description,
                          @ToolParam(required = false) Long amountCents,
                          @ToolParam(required = false) Category category) {
        return select(new Decision(Intent.CORRECT, new Draft(description, amountCents, category), null, null),
                "Correção interpretada. Ainda exige confirmação; não gravou transação.");
    }
    @Tool(name = "replace_proposal", description = "Substitui proposta pendente SOMENTE quando o usuário disser explicitamente substituir/trocar. Não use para um novo gasto sem autorização de substituição.")
    public Object replace(@ToolParam(required = false) String description,
                          @ToolParam(required = false) Long amountCents,
                          @ToolParam(required = false) Category category) {
        return select(new Decision(Intent.REPLACE, new Draft(description, amountCents, category), null, null),
                "Substituição preparada. A nova proposta também precisa de confirmação.");
    }
    @Tool(name = "list_transactions", description = "Somente pedidos explícitos de LISTAR transações. Não use para 'quanto' ou continuação de consulta de total. Categoria null lista todas.")
    public Object list(@ToolParam(required = false) Category category) {
        if (decision != null) return "Somente uma ação por mensagem.";
        return select(new Decision(Intent.LIST, null, category, null), queries.list(category));
    }
    @Tool(name = "transaction_totals", description = "Responde QUANTO foi gasto, inclusive 'e na farmácia?' após uma consulta de total. Não suporta datas. Categoria null consulta todas. Valores em REAIS.")
    public Object totals(@ToolParam(required = false) Category category) {
        if (decision != null) return "Somente uma ação por mensagem.";
        return select(new Decision(Intent.TOTAL, null, category, null), queries.totals(category));
    }
    @Tool(name = "category_summary", description = "Compara categorias e identifica onde há mais gastos. Totais calculados em Java, valores em REAIS.")
    public Object summary() {
        if (decision != null) return "Somente uma ação por mensagem.";
        return select(new Decision(Intent.SUMMARY, null, null, null), queries.totals(null));
    }
    @Tool(name = "ask_clarification", description = "Pede esclarecimento quando intenção ou categoria não puder ser determinada. Nunca afirme que salvou algo.")
    public Object clarify(String question) {
        return select(new Decision(Intent.CLARIFY, null, null, question), question);
    }
    @Tool(name = "multiple_expenses", description = "Use se a mensagem contiver mais de um gasto. Esta versão aceita um por vez; não prepare parcialmente.")
    public Object multiple() {
        return select(new Decision(Intent.MULTIPLE, null, null, null), "Solicite um gasto por vez.");
    }
    @Tool(name = "unsupported_request", description = "Use para ações fora do escopo: pagamentos, exclusões, dados externos, consulta por data ou assuntos não financeiros.")
    public Object unsupported() {
        return select(new Decision(Intent.UNSUPPORTED, null, null, null), "Ação fora do escopo.");
    }
    private Object select(Decision next, Object result) {
        if (decision != null) return "Somente uma ação por mensagem.";
        decision = next; data = result;
        return result;
    }
}
