package dio.budgeting.infrastructure.persistence.assistant;

import jakarta.persistence.*;
import lombok.*;
import java.util.UUID;

@Entity
@Table(name = "assistant_message", indexes = @Index(name = "idx_assistant_message_conversation", columnList = "conversationId,id"))
@Getter @NoArgsConstructor
public class MessageEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false) private UUID conversationId;
    @Column(nullable = false) private String role;
    @Lob @Column(nullable = false, length = 16384) private String content;
    public MessageEntity(UUID conversationId, String role, String content) {
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
    }
}
