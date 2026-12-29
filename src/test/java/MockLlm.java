import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** Fake OpenAI-compatible LLM with 1.5s latency, for testing. Run: java src/test/java/MockLlm.java 9000 */
public class MockLlm {
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 9000;
        HttpServer s = HttpServer.create(new InetSocketAddress(port), 0);
        s.createContext("/", ex -> {
            String q = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).toLowerCase();
            try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
            String ans = q.contains("password") ? "To reset your password open Settings > Security and choose Reset password."
                    : q.contains("refund") ? "Refunds are processed within 5-7 business days."
                    : "This is a mock LLM answer.";
            byte[] out = ("{\"id\":\"mock\",\"object\":\"chat.completion\",\"choices\":[{\"index\":0,\"message\":"
                    + "{\"role\":\"assistant\",\"content\":\"" + ans + "\"},\"finish_reason\":\"stop\"}]}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        s.start();
        System.out.println("Mock LLM listening on http://localhost:" + port);
    }
}
