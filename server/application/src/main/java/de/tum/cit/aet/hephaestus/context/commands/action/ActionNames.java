package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Finds an action by the name that its owner gave it. The key of the action ends with that name. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ActionNames {
    private final ActionStore store;

    /**
     * Holds a name in the workspace until the transaction ends, also when no action has it yet. So of two callers, the
     * second sees what the first did.
     */
    public void lock(long workspaceId, String name) {
        store.lockName(workspaceId, name);
    }

    /** The newest action of the kind about this person whose key ends with {@code suffix}. */
    public Optional<LaneAction> newest(long workspaceId, long account, ActionKind kind, String suffix) {
        return store.newestOfAccount(workspaceId, account, kind, suffix);
    }
}
