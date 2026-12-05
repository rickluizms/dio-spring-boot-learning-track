package dio.budgeting.application.assistant;
import org.springframework.core.io.Resource;
public interface AudioGateway {
    String transcribe(Resource audio);
    byte[] speak(String text);
}
