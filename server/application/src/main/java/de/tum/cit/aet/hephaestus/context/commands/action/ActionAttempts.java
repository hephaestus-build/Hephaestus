package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.Collection;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** How the attempts of a kind go on this instance, over all workspaces. It names no action and no content. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ActionAttempts {
    private final ActionStore store;

    /** The most attempts of a live action of these kinds; 0 when none is live. */
    public int maxLive(Collection<ActionKind> kinds) {
        return store.maxLiveAttempts(kinds);
    }

    /** The newest attempt of a kind; empty while no attempt is on record. */
    public Optional<LastAttempt> last(ActionKind kind) {
        return store.lastAttempt(kind);
    }
}
