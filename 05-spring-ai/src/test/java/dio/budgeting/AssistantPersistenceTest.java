package dio.budgeting;

import dio.budgeting.application.assistant.*;
import dio.budgeting.domain.Category;
import dio.budgeting.infrastructure.persistence.assistant.*;
import dio.budgeting.infrastructure.persistence.repository.TransactionEntityRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.util.UUID;
import static dio.budgeting.application.assistant.AssistantModels.*;
import static org.assertj.core.api.Assertions.*;

class AssistantPersistenceTest {
    @TempDir Path directory;

    @Test void proposalAndHistorySurviveFullApplicationRestart() {
        String url = "jdbc:h2:file:" + directory.resolve("assistant").toAbsolutePath().toString().replace('\\', '/')
                + ";MODE=MySQL;DB_CLOSE_ON_EXIT=FALSE";
        String[] arguments = {"--spring.datasource.url=" + url, "--spring.jpa.hibernate.ddl-auto=update",
                "--spring.main.banner-mode=off", "--logging.level.root=WARN"};
        UUID id = UUID.randomUUID();
        try (var first = new SpringApplicationBuilder(BudgetingApplication.class).web(WebApplicationType.NONE).run(arguments)) {
            new TransactionTemplate(first.getBean(PlatformTransactionManager.class)).executeWithoutResult(status -> {
                var conversation = new ConversationEntity(id);
                var proposal = first.getBean(ProposalRepository.class)
                        .save(new ProposalEntity(id, new Draft("Mercado", 5000L, Category.GROCERIES)));
                conversation.setCurrentProposalId(proposal.getId());
                conversation.setConfirmationReady(true);
                first.getBean(ConversationRepository.class).save(conversation);
                first.getBean(MessageRepository.class).save(new MessageEntity(id, "user", "Gastei cinquenta no mercado"));
                first.getBean(MessageRepository.class).save(new MessageEntity(id, "assistant", "Posso registrar?"));
            });
        }
        try (var second = new SpringApplicationBuilder(BudgetingApplication.class).web(WebApplicationType.NONE).run(arguments)) {
            assertThat(second.getBean(MessageRepository.class).findTop20ByConversationIdOrderByIdDesc(id)).hasSize(2);
            var assistant = second.getBean(AssistantService.class);
            var reply = assistant.message(id, "confirmo");
            assertThat(reply.status()).isEqualTo("CONFIRMED");
            assertThat(assistant.message(id, "confirmo").transactionId()).isEqualTo(reply.transactionId());
            assertThat(second.getBean(TransactionEntityRepository.class).count()).isEqualTo(1);
        }
    }
}
