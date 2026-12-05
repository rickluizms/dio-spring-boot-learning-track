package dio.budgeting.application.assistant;

import java.util.List;
import dio.budgeting.application.assistant.AssistantModels.*;

public interface AssistantInterpreter {
    Interpretation interpret(String text, List<Turn> history, ProposalView pending);
}
