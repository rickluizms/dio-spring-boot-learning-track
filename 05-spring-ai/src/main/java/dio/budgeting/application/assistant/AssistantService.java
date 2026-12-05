package dio.budgeting.application.assistant;

import dio.budgeting.application.PersistTransactionUseCase;
import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.infrastructure.persistence.assistant.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.text.Normalizer;
import java.text.NumberFormat;
import java.util.*;
import static dio.budgeting.application.assistant.AssistantModels.*;

@Service
public class AssistantService {
    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    private static final Set<String> CONFIRM = Set.of("sim", "confirmo", "confirmar", "sim confirmo",
            "pode registrar", "pode salvar", "pode confirmar", "sim pode registrar", "sim pode salvar");
    private static final Set<String> CANCEL = Set.of("cancela", "cancelar", "cancele", "pode cancelar",
            "nao", "nao confirmo", "nao registrar", "nao salve");
    private final ConversationRepository conversations;
    private final ProposalRepository proposals;
    private final MessageRepository messages;
    private final PersistTransactionUseCase persist;
    private final AssistantInterpreter interpreter;

    public AssistantService(ConversationRepository conversations, ProposalRepository proposals,
                            MessageRepository messages, PersistTransactionUseCase persist,
                            AssistantInterpreter interpreter) {
        this.conversations = conversations; this.proposals = proposals; this.messages = messages;
        this.persist = persist; this.interpreter = interpreter;
    }

    @Transactional(timeout = 180)
    public Reply message(UUID conversationId, String text) {
        if (text == null || text.isBlank() || text.length() > 4000)
            throw new AssistantException(400, "Envie uma mensagem de 1 a 4000 caracteres.");
        var conversation = conversation(conversationId);
        var proposal = current(conversation);
        var normalized = normalize(text);
        Reply reply;
        if (CONFIRM.contains(normalized)) {
            reply = confirm(conversation, proposal);
        } else if (CANCEL.contains(normalized)) {
            if (pending(proposal)) {
                proposal.setStatus(ProposalStatus.CANCELLED);
                conversation.setConfirmationReady(false);
                reply = reply(conversation, proposal, "Proposta cancelada. Nenhuma transação foi registrada.", "CANCELLED", null);
            } else {
                reply = reply(conversation, proposal, "Não há proposta pendente para cancelar.", "READY", null);
            }
        } else {
            Interpretation interpreted;
            try {
                interpreted = interpreter.interpret(text, history(conversation.getId()),
                        pending(proposal) ? proposal.view() : null);
            } catch (RuntimeException ex) {
                log.warn("Falha de interpretação na conversa {}: {}", conversation.getId(), ex.getClass().getSimpleName());
                return reply(conversation, proposal,
                        "Não foi possível consultar o modelo. Sua proposta foi preservada; tente novamente.", "ERROR", null);
            }
            if (interpreted != null && interpreted.decision() != null
                    && interpreted.decision().intent() == Intent.REPLACE
                    && !normalized.matches(".*\\b(substituir|substitua|substitui|trocar|troque|troca)\\b.*")) {
                conversation.setConfirmationReady(false);
                reply = reply(conversation, proposal, "Para substituir a proposta, diga 'substituir' com os dados do novo gasto.", "NEEDS_REPLACEMENT_CONFIRMATION", null);
            } else {
                reply = apply(conversation, proposal, interpreted);
            }
        }
        messages.save(new MessageEntity(conversation.getId(), "user", text.strip()));
        messages.save(new MessageEntity(conversation.getId(), "assistant", reply.reply()));
        return reply;
    }

    @Transactional
    public Reply failure(UUID conversationId, String message) {
        var conversation = conversation(conversationId);
        return reply(conversation, current(conversation), message, "ERROR", null);
    }

    private ConversationEntity conversation(UUID id) {
        if (id == null) {
            var created = conversations.saveAndFlush(new ConversationEntity(UUID.randomUUID()));
            return conversations.lockById(created.getId()).orElseThrow();
        }
        return conversations.lockById(id)
                .orElseThrow(() -> new AssistantException(404, "Conversa não encontrada. Omita conversationId para iniciar uma nova."));
    }

    private ProposalEntity current(ConversationEntity conversation) {
        return conversation.getCurrentProposalId() == null ? null
                : proposals.findById(conversation.getCurrentProposalId()).orElseThrow();
    }

    private List<Turn> history(UUID id) {
        var recent = new ArrayList<>(messages.findTop20ByConversationIdOrderByIdDesc(id));
        Collections.reverse(recent);
        return recent.stream().map(m -> new Turn(m.getRole(), m.getContent())).toList();
    }

    private Reply apply(ConversationEntity conversation, ProposalEntity proposal, Interpretation interpretation) {
        if (interpretation == null || interpretation.decision() == null)
            return reply(conversation, proposal, "Não identifiquei uma ação financeira. Informe um gasto ou consulte suas transações.", "READY", null);
        var decision = interpretation.decision();
        if (decision.intent() == null)
            return reply(conversation, proposal, "Não identifiquei uma ação financeira válida.", "READY", null);
        return switch (decision.intent()) {
            case PREPARE, CORRECT, REPLACE -> prepare(conversation, proposal, decision);
            case LIST, TOTAL, SUMMARY -> reply(conversation, proposal,
                    interpretation.explanation() == null || interpretation.explanation().isBlank()
                            ? "Resultado da consulta: " + interpretation.data() : interpretation.explanation(),
                    "ANSWERED", interpretation.data());
            case MULTIPLE -> reply(conversation, proposal,
                    "Identifiquei mais de um gasto. Nesta versão, informe um gasto por vez; a proposta atual foi preservada.", "NEEDS_CLARIFICATION", null);
            case CLARIFY -> reply(conversation, proposal,
                    decision.clarification() == null || decision.clarification().isBlank()
                            ? "Preciso de mais informações. Informe descrição, valor e categoria do gasto."
                            : decision.clarification(), "NEEDS_CLARIFICATION", null);
            case UNSUPPORTED -> reply(conversation, proposal,
                    "Posso preparar gastos e consultar transações e totais de mercado, farmácia e automóvel. Não realizo pagamentos, exclusões ou consultas por data.", "UNSUPPORTED", null);
        };
    }

    private Reply prepare(ConversationEntity conversation, ProposalEntity proposal, Decision decision) {
        if (decision.draft() == null)
            return reply(conversation, proposal, "Informe descrição, valor e categoria do gasto.", "NEEDS_CLARIFICATION", null);
        if (pending(proposal) && decision.intent() == Intent.PREPARE) {
            conversation.setConfirmationReady(false);
            return reply(conversation, proposal,
                    "Já existe uma proposta pendente: " + describe(proposal.draft())
                            + ". Deseja substituí-la pelo novo gasto? Diga 'substituir' com os dados do novo gasto, ou 'cancela'.",
                    "NEEDS_REPLACEMENT_CONFIRMATION", null);
        }
        if (!pending(proposal) && decision.intent() == Intent.CORRECT)
            return reply(conversation, proposal, "Não há proposta pendente para corrigir. Informe um novo gasto.", "NEEDS_CLARIFICATION", null);
        Draft draft = decision.intent() == Intent.CORRECT ? proposal.draft().merge(decision.draft()) : decision.draft();
        if (draft.description() != null && draft.description().length() > 255)
            return reply(conversation, proposal, "Use uma descrição com até 255 caracteres. A proposta anterior foi preservada.", "NEEDS_CLARIFICATION", null);
        if (decision.intent() == Intent.CORRECT) {
            proposal.apply(draft);
        } else {
            if (pending(proposal)) proposal.setStatus(ProposalStatus.CANCELLED);
            proposal = proposals.save(new ProposalEntity(conversation.getId(), draft));
            conversation.setCurrentProposalId(proposal.getId());
        }
        return proposalReply(conversation, proposal);
    }

    private Reply confirm(ConversationEntity conversation, ProposalEntity proposal) {
        if (!pending(proposal)) {
            if (proposal != null && proposal.getStatus() == ProposalStatus.CONFIRMED)
                return reply(conversation, proposal, "Esta proposta já foi registrada. Nenhuma transação adicional foi criada.", "CONFIRMED", null);
            return reply(conversation, proposal, "Não há proposta pendente. Informe um gasto primeiro.", "READY", null);
        }
        if (!proposal.draft().complete() || !conversation.isConfirmationReady())
            return proposalReply(conversation, proposal);
        var draft = proposal.draft();
        var saved = persist.execute(new PersistTransactionInput(draft.description().strip(), draft.amountCents(), draft.category()));
        proposal.setStatus(ProposalStatus.CONFIRMED);
        conversation.setConfirmationReady(false);
        proposal.setTransactionId(UUID.fromString(saved.id()));
        return reply(conversation, proposal, "Registrado: " + describe(draft) + ".", "CONFIRMED", saved);
    }

    private Reply proposalReply(ConversationEntity conversation, ProposalEntity proposal) {
        var draft = proposal.draft();
        conversation.setConfirmationReady(draft.complete());
        if (draft.complete())
            return reply(conversation, proposal, "Proposta: " + describe(draft)
                    + ". Posso registrar? Responda 'confirmo', corrija os dados ou diga 'cancela'.", "AWAITING_CONFIRMATION", null);
        var missing = new ArrayList<String>();
        if (draft.description() == null || draft.description().isBlank()) missing.add("descrição");
        if (draft.amountCents() == null || draft.amountCents() <= 0) missing.add("valor positivo");
        if (draft.category() == null) missing.add("categoria (mercado, farmácia ou automóvel)");
        return reply(conversation, proposal, "Ainda falta: " + String.join(", ", missing) + ". Nenhuma transação foi registrada.", "NEEDS_CLARIFICATION", null);
    }

    private Reply reply(ConversationEntity conversation, ProposalEntity proposal, String text, String status, Object data) {
        return new Reply(conversation.getId(), text, status, pending(proposal) ? proposal.view() : null,
                proposal == null ? null : proposal.getTransactionId(), null, data);
    }
    private static boolean pending(ProposalEntity proposal) {
        return proposal != null && proposal.getStatus() == ProposalStatus.PENDING;
    }
    private static String describe(Draft draft) {
        var amount = draft.amountCents() == null ? "valor não informado"
                : NumberFormat.getCurrencyInstance(Locale.of("pt", "BR")).format(java.math.BigDecimal.valueOf(draft.amountCents(), 2));
        return (draft.description() == null ? "descrição não informada" : draft.description()) + ", " + amount
                + ", categoria " + (draft.category() == null ? "não informada" : draft.category());
    }
    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").strip().replaceAll("\\s+", " ");
    }
}
