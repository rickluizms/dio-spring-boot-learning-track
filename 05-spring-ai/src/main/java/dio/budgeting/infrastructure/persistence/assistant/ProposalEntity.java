package dio.budgeting.infrastructure.persistence.assistant;

import jakarta.persistence.*;
import lombok.*;
import java.util.UUID;
import java.math.BigDecimal;
import dio.budgeting.domain.Category;
import static dio.budgeting.application.assistant.AssistantModels.*;

@Entity
@Table(name = "assistant_proposal")
@Getter @Setter @NoArgsConstructor
public class ProposalEntity {
    @Id private UUID id;
    @Column(nullable = false) private UUID conversationId;
    private String description;
    private Long amountCents;
    @Enumerated(EnumType.STRING) private Category category;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private ProposalStatus status;
    @Column(unique = true) private UUID transactionId;

    public ProposalEntity(UUID conversationId, Draft draft) {
        id = UUID.randomUUID();
        this.conversationId = conversationId;
        status = ProposalStatus.PENDING;
        apply(draft);
    }
    public Draft draft() { return new Draft(description, amountCents, category); }
    public void apply(Draft draft) {
        description = draft.description();
        amountCents = draft.amountCents();
        category = draft.category();
    }
    public ProposalView view() {
        return new ProposalView(id, description, amountCents,
                amountCents == null ? null : BigDecimal.valueOf(amountCents, 2), category, status);
    }
}
