package de.tum.cit.aet.hephaestus.aimodels.runtime;

import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/** Removes the prompt and the answer of a workspace's text run from the runtime. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class WorkspaceTextErasures {
    private final RuntimeClient runtime;

    /** A stored event. The rows of the run can be gone when it arrives. */
    public record Erase(long workspaceId, @ContentFree String run) {}

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void erase(Erase erase) {
        var reply = runtime.eraseText(erase.workspaceId(), erase.run());
        if (!reply.path("ok").asBoolean(false)
                || !reply.path("value").path("state").asString("").equals("absent"))
            throw new IllegalStateException("The runtime has not confirmed the erase of a text run.");
    }
}
