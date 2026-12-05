package dio.budgeting;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import dio.budgeting.application.assistant.AssistantInterpreter;
import dio.budgeting.application.assistant.AudioGateway;

@SpringBootTest
class BudgetingApplicationTests {
    @MockitoBean AssistantInterpreter interpreter;
    @MockitoBean AudioGateway audio;

    @Test
    void contextLoads() {
    }

}
