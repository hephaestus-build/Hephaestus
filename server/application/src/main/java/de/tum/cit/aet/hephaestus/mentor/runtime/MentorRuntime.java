package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** An absent runtime cannot confirm an empty history, an erasure, or a transfer. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MentorRuntime {
    private final ObjectProvider<RuntimeClient> clients;

    public RuntimeClient requireClient() {
        var client = clients.getIfAvailable();
        if (client == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        return client;
    }
}
