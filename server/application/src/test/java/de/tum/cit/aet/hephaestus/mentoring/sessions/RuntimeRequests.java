package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A runtime that takes one request of one key once for each session, as the real one does. */
final class RuntimeRequests {
    final RuntimeClient client = mock(RuntimeClient.class);
    private final Set<String> taken = new TreeSet<>();

    RuntimeRequests(String answer) {
        var reply = new JsonMapper().readTree(answer);
        when(client.post(any(), anyLong(), any(), any(), any(), any())).thenAnswer(call -> {
            taken.add(call.getArgument(2) + " " + keyOf(call.getArgument(4), call.getArgument(5)));
            return reply;
        });
    }

    /** The end of looks has a new key each time, and the session ends nothing more when it hears the same end again. */
    private static String keyOf(String key, JsonNode body) {
        var input = body.path("body");
        return input.path("kind").asString("").equals("uncopy") ? input.toString() : key;
    }

    PersonalSessionRuntime runtime() {
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("runtime", client);
        return new PersonalSessionRuntime(beans.getBeanProvider(RuntimeClient.class));
    }

    long takenBy(String address) {
        return taken.stream()
                .filter(one -> one.startsWith("session:" + address + " "))
                .count();
    }
}
