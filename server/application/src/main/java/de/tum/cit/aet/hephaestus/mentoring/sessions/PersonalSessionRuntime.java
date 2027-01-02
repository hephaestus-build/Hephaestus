package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** An absent runtime cannot confirm an empty history, an erasure, or a transfer. */
@Component
@RequiredArgsConstructor
public class PersonalSessionRuntime {
    private final ObjectProvider<RuntimeClient> clients;

    /** Without a runtime Hephaestus is not set up here: no person can ask, whatever model the workspace has. */
    public boolean isPresent() {
        return clients.getIfAvailable() != null;
    }

    public RuntimeClient requireClient() {
        var client = clients.getIfAvailable();
        if (client == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        return client;
    }
}
