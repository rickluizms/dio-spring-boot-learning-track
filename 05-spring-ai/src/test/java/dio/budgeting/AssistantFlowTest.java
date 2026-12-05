package dio.budgeting;

import dio.budgeting.application.*;
import dio.budgeting.application.assistant.*;
import dio.budgeting.application.input.PersistTransactionInput;
import dio.budgeting.domain.Category;
import dio.budgeting.infrastructure.persistence.assistant.*;
import dio.budgeting.infrastructure.persistence.repository.TransactionEntityRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.mock.web.MockMultipartFile;
import java.util.*;
import java.util.concurrent.*;
import static dio.budgeting.application.assistant.AssistantModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
class AssistantFlowTest {
    @Autowired AssistantService service;
    @Autowired AssistantAudioService audioService;
    @Autowired FinancialQueries queries;
    @Autowired PersistTransactionUseCase persist;
    @Autowired ConversationRepository conversations;
    @Autowired ProposalRepository proposals;
    @Autowired MessageRepository messages;
    @Autowired TransactionEntityRepository transactions;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoBean AssistantInterpreter interpreter;
    @MockitoBean AudioGateway audio;

    @BeforeEach void clean() {
        messages.deleteAll(); conversations.deleteAll(); proposals.deleteAll(); transactions.deleteAll();
    }
    private void decide(Intent intent, Draft draft) {
        when(interpreter.interpret(anyString(), anyList(), nullable(ProposalView.class)))
                .thenReturn(new Interpretation(new Decision(intent, draft, null, null), null, null));
    }
    private Reply prepare() {
        decide(Intent.PREPARE, new Draft("Compras no mercado", 5000L, Category.GROCERIES));
        return service.message(null, "Gastei cinquenta no mercado");
    }

    @Test void preparesWithoutWritingAndConfirmsExactCents() {
        var proposal = prepare();
        assertThat(proposal.status()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(proposal.pendingTransaction().amount()).isEqualByComparingTo("50.00");
        assertThat(transactions.count()).isZero();
        var confirmed = service.message(proposal.conversationId(), "Sim!");
        assertThat(confirmed.status()).isEqualTo("CONFIRMED");
        assertThat(confirmed.transactionId()).isNotNull();
        assertThat(transactions.findAll().getFirst().getAmount()).isEqualTo(5000);
        assertThat(queries.totals(null).total()).isEqualByComparingTo("50.00");
    }
    @Test void asksMissingFieldsAndDoesNotConfirmIncompleteProposal() {
        decide(Intent.PREPARE, new Draft(null, 5000L, null));
        var proposal = service.message(null, "Gastei cinquenta");
        assertThat(proposal.status()).isEqualTo("NEEDS_CLARIFICATION");
        assertThat(proposal.reply()).contains("descrição", "categoria");
        assertThat(service.message(proposal.conversationId(), "confirmo").status()).isEqualTo("NEEDS_CLARIFICATION");
        assertThat(transactions.count()).isZero();
        decide(Intent.CORRECT, new Draft("Compras", null, Category.GROCERIES));
        var completed = service.message(proposal.conversationId(), "Foi em compras no mercado");
        assertThat(completed.pendingTransaction().amountCents()).isEqualTo(5000L);
        assertThat(completed.status()).isEqualTo("AWAITING_CONFIRMATION");
    }
    @Test void correctionRequiresFreshConfirmation() {
        var first = prepare();
        decide(Intent.CORRECT, new Draft(null, 1500L, null));
        var corrected = service.message(first.conversationId(), "Não, foram quinze reais");
        assertThat(corrected.pendingTransaction().description()).isEqualTo("Compras no mercado");
        assertThat(corrected.pendingTransaction().amountCents()).isEqualTo(1500L);
        assertThat(transactions.count()).isZero();
        service.message(first.conversationId(), "confirmo");
        assertThat(transactions.findAll().getFirst().getAmount()).isEqualTo(1500);
    }
    @Test void cancelNeverWrites() {
        var first = prepare();
        assertThat(service.message(first.conversationId(), "Cancela.").status()).isEqualTo("CANCELLED");
        service.message(first.conversationId(), "confirmo");
        assertThat(transactions.count()).isZero();
        assertThat(proposals.findById(first.pendingTransaction().id()).orElseThrow().getStatus()).isEqualTo(ProposalStatus.CANCELLED);
    }
    @Test void queriesPreserveProposalAndUseRecordedTransactionsOnly() {
        var first = prepare();
        when(interpreter.interpret(anyString(), anyList(), nullable(ProposalView.class)))
                .thenReturn(new Interpretation(new Decision(Intent.TOTAL, null, Category.GROCERIES, null),
                        "Não há gastos registrados.", queries.totals(Category.GROCERIES)));
        var answer = service.message(first.conversationId(), "Quanto gastei no mercado?");
        assertThat(answer.pendingTransaction().id()).isEqualTo(first.pendingTransaction().id());
        assertThat(((Totals) answer.data()).count()).isZero();
        assertThat(transactions.count()).isZero();
    }
    @Test void newExpenseNeedsExplicitReplacementAndReplacementStillNeedsConfirmation() {
        var first = prepare();
        decide(Intent.PREPARE, new Draft("Remédio", 2000L, Category.PHARMA));
        var blocked = service.message(first.conversationId(), "Gastei vinte na farmácia");
        assertThat(blocked.status()).isEqualTo("NEEDS_REPLACEMENT_CONFIRMATION");
        assertThat(blocked.pendingTransaction().amountCents()).isEqualTo(5000L);
        var ambiguousYes = service.message(first.conversationId(), "sim");
        assertThat(ambiguousYes.status()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(transactions.count()).isZero();
        decide(Intent.REPLACE, new Draft("Remédio", 2000L, Category.PHARMA));
        var unapproved = service.message(first.conversationId(), "Gastei vinte na farmácia");
        assertThat(unapproved.pendingTransaction().amountCents()).isEqualTo(5000L);
        var replaced = service.message(first.conversationId(), "Substituir pelo gasto de vinte na farmácia");
        assertThat(replaced.pendingTransaction().id()).isNotEqualTo(first.pendingTransaction().id());
        assertThat(replaced.status()).isEqualTo("AWAITING_CONFIRMATION");
        assertThat(proposals.findById(first.pendingTransaction().id()).orElseThrow().getStatus()).isEqualTo(ProposalStatus.CANCELLED);
        assertThat(transactions.count()).isZero();
    }
    @Test void repeatedAndConcurrentConfirmationsCreateExactlyOneTransaction() throws Exception {
        var first = prepare();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var barrier = new CountDownLatch(1);
            Callable<Reply> confirm = () -> { barrier.await(); return service.message(first.conversationId(), "confirmo"); };
            var one = executor.submit(confirm);
            var two = executor.submit(confirm);
            barrier.countDown();
            assertThat(one.get(20, TimeUnit.SECONDS).transactionId()).isEqualTo(two.get(20, TimeUnit.SECONDS).transactionId());
        }
        var repeated = service.message(first.conversationId(), "sim");
        assertThat(repeated.status()).isEqualTo("CONFIRMED");
        assertThat(transactions.count()).isEqualTo(1);
    }
    @Test void survivesServiceRecreationAndMemoryWindow() {
        var first = prepare();
        decide(Intent.CLARIFY, null);
        for (int i = 0; i < 12; i++) service.message(first.conversationId(), "Preciso esclarecer " + i);
        verify(interpreter, atLeastOnce()).interpret(anyString(), argThat(h -> h.size() == 20), any(ProposalView.class));
        var recreated = new AssistantService(conversations, proposals, messages, persist, interpreter);
        var confirmed = new TransactionTemplate(transactionManager)
                .execute(status -> recreated.message(first.conversationId(), "confirmo"));
        assertThat(confirmed.status()).isEqualTo("CONFIRMED");
        assertThat(transactions.count()).isEqualTo(1);
    }
    @Test void isolatesConversationsAndRejectsUnknownId() {
        var first = prepare();
        var unrelated = service.message(null, "confirmo");
        assertThat(unrelated.conversationId()).isNotEqualTo(first.conversationId());
        assertThat(transactions.count()).isZero();
        assertThatThrownBy(() -> service.message(UUID.randomUUID(), "confirmo"))
                .isInstanceOf(AssistantException.class).hasMessageContaining("não encontrada");
    }
    @Test void providerFailurePreservesPendingProposal() {
        var first = prepare();
        when(interpreter.interpret(anyString(), anyList(), nullable(ProposalView.class)))
                .thenThrow(new IllegalStateException("provider unavailable"));
        var failed = service.message(first.conversationId(), "Altere a descrição");
        assertThat(failed.status()).isEqualTo("ERROR");
        assertThat(failed.pendingTransaction().id()).isEqualTo(first.pendingTransaction().id());
        assertThat(service.message(first.conversationId(), "confirmo").status()).isEqualTo("CONFIRMED");
        assertThat(transactions.count()).isEqualTo(1);
    }
    @Test void multipleExpensesDoNotModifyPendingProposal() {
        var first = prepare();
        decide(Intent.MULTIPLE, null);
        var response = service.message(first.conversationId(), "80 no mercado e 25 na farmácia");
        assertThat(response.status()).isEqualTo("NEEDS_CLARIFICATION");
        assertThat(response.pendingTransaction().id()).isEqualTo(first.pendingTransaction().id());
        assertThat(transactions.count()).isZero();
    }
    @Test void moneyTotalsAndCategoryFiltersAreExact() {
        persist.execute(new PersistTransactionInput("Mercado", 5000, Category.GROCERIES));
        persist.execute(new PersistTransactionInput("Farmácia", 1590, Category.PHARMA));
        assertThat(queries.totals(null).total()).isEqualByComparingTo("65.90");
        assertThat(queries.totals(Category.GROCERIES).total()).isEqualByComparingTo("50.00");
        assertThat(queries.totals(Category.AUTO).count()).isZero();
        assertThat(queries.list(Category.PHARMA).getFirst().value()).isEqualByComparingTo("15.90");
        assertThatThrownBy(() -> persist.execute(new PersistTransactionInput("Erro", -1, Category.AUTO)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void transcriptionFailurePreservesProposalAndValidatesUploads() {
        var first = prepare();
        var file = new MockMultipartFile("file", "voice.wav", "audio/wav", new byte[]{1, 2});
        when(audio.transcribe(any())).thenThrow(new IllegalStateException("provider"));
        var failed = audioService.message(first.conversationId(), file);
        assertThat(failed.status()).isEqualTo("ERROR");
        assertThat(failed.pendingTransaction().id()).isEqualTo(first.pendingTransaction().id());
        assertThatThrownBy(() -> audioService.message(first.conversationId(),
                new MockMultipartFile("file", "empty.wav", "audio/wav", new byte[0])))
                .isInstanceOf(AssistantException.class);
        assertThatThrownBy(() -> audioService.message(first.conversationId(),
                new MockMultipartFile("file", "notes.txt", "text/plain", new byte[]{1})))
                .isInstanceOf(AssistantException.class);
    }
    @Test void ambiguousAffirmativeDoesNotSaveAndInvalidMessageIsRejected() {
        var first = prepare();
        decide(Intent.CLARIFY, null);
        service.message(first.conversationId(), "sim mas não sei");
        assertThat(transactions.count()).isZero();
        assertThatThrownBy(() -> service.message(first.conversationId(), " "))
                .isInstanceOf(AssistantException.class);
    }

    @Test void persistsMaximumLengthUnicodeMessageWithoutTruncation() {
        decide(Intent.CLARIFY, null);
        String text = "á".repeat(4000);
        var reply = service.message(null, text);
        assertThat(reply.status()).isEqualTo("NEEDS_CLARIFICATION");
        var stored = messages.findTop20ByConversationIdOrderByIdDesc(reply.conversationId()).stream()
                .filter(message -> message.getRole().equals("user")).findFirst().orElseThrow();
        assertThat(stored.getContent()).isEqualTo(text);
    }
}
