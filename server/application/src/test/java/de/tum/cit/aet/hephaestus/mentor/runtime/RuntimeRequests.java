package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

/** A runtime that takes one request of one key once for each session, as the real one does. */
final class RuntimeRequests {
    final RuntimeClient client = mock(RuntimeClient.class);
    private final Set<String> taken = new TreeSet<>();

    RuntimeRequests(String answer) {
        var reply = new JsonMapper().readTree(answer);
        when(client.post(any(), anyLong(), any(), any(), anyLong(), any(), any(), any()))
                .thenAnswer(call -> {
                    taken.add(call.getArgument(2) + " " + call.getArgument(6));
                    return reply;
                });
    }

    MentorRuntime runtime() {
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("runtime", client);
        return new MentorRuntime(beans.getBeanProvider(RuntimeClient.class));
    }

    long takenBy(String address) {
        return taken.stream()
                .filter(one -> one.startsWith("session:" + address + " "))
                .count();
    }
}
