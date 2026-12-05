package dio.budgeting.infrastructure.persistence.assistant;

import jakarta.persistence.*;
import lombok.*;
import java.util.UUID;

@Entity
@Table(name = "assistant_conversation")
@Getter @Setter @NoArgsConstructor
public class ConversationEntity {
    @Id private UUID id;
    private UUID currentProposalId;
    private boolean confirmationReady;
    @Version private long version;
    public ConversationEntity(UUID id) { this.id = id; }
}
