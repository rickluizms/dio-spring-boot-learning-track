package dio.budgeting.infrastructure.persistence.assistant;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;
public interface MessageRepository extends JpaRepository<MessageEntity, Long> {
    List<MessageEntity> findTop20ByConversationIdOrderByIdDesc(UUID conversationId);
}
