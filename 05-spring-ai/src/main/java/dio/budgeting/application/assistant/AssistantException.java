package dio.budgeting.application.assistant;

public class AssistantException extends RuntimeException {
    private final int status;
    public AssistantException(int status, String message) { super(message); this.status = status; }
    public int status() { return status; }
}
