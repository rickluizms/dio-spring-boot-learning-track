package dio.budgeting.application.assistant;

import dio.budgeting.domain.Category;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AssistantModels {
    private AssistantModels() {}
    public enum Intent { PREPARE, CORRECT, REPLACE, LIST, TOTAL, SUMMARY, CLARIFY, MULTIPLE, UNSUPPORTED }
    public enum ProposalStatus { PENDING, CONFIRMED, CANCELLED }
    public record Turn(String role, String text) {}
    public record Draft(String description, Long amountCents, Category category) {
        public boolean complete() {
            return description != null && !description.isBlank() && description.length() <= 255
                    && amountCents != null && amountCents > 0 && category != null;
        }
        public Draft merge(Draft correction) {
            return new Draft(correction.description() == null ? description : correction.description(),
                    correction.amountCents() == null ? amountCents : correction.amountCents(),
                    correction.category() == null ? category : correction.category());
        }
    }
    public record Decision(Intent intent, Draft draft, Category category, String clarification) {}
    public record Interpretation(Decision decision, String explanation, Object data) {}
    public record ProposalView(UUID id, String description, Long amountCents, BigDecimal amount,
                               Category category, ProposalStatus status) {}
    public record Reply(UUID conversationId, String reply, String status, ProposalView pendingTransaction,
                        UUID transactionId, String transcription, Object data) {
        public Reply withTranscription(String text) {
            return new Reply(conversationId, reply, status, pendingTransaction, transactionId, text, data);
        }
    }
    public record Totals(long count, BigDecimal total, Map<Category, BigDecimal> byCategory) {}
}
