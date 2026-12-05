package dio.budgeting;

import dio.budgeting.application.assistant.*;
import dio.budgeting.domain.Category;
import dio.budgeting.infrastructure.ai.AssistantTools;
import org.junit.jupiter.api.Test;
import static dio.budgeting.application.assistant.AssistantModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AssistantToolsTest {
    @Test void preparationSelectsStructuredIntentWithoutAnyFinancialWrite() {
        var queries = mock(FinancialQueries.class);
        var tools = new AssistantTools(queries);
        tools.prepare(null, 5000L, null);
        assertThat(tools.decision().intent()).isEqualTo(Intent.PREPARE);
        assertThat(tools.decision().draft().category()).isNull();
        tools.correct("unexpected", 1L, Category.AUTO);
        assertThat(tools.decision().intent()).isEqualTo(Intent.PREPARE);
        verifyNoInteractions(queries);
    }
    @Test void readsOnlyTheSelectedToolAndRejectsAdditionalActions() {
        var queries = mock(FinancialQueries.class);
        var totals = new Totals(0, new java.math.BigDecimal("0.00"), java.util.Map.of());
        when(queries.totals(Category.PHARMA)).thenReturn(totals);
        var tools = new AssistantTools(queries);
        assertThat(tools.totals(Category.PHARMA)).isEqualTo(totals);
        tools.list(Category.GROCERIES);
        verify(queries).totals(Category.PHARMA);
        verifyNoMoreInteractions(queries);
    }
}
