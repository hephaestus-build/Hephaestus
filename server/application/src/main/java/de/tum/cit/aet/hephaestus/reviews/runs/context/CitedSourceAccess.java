package de.tum.cit.aet.hephaestus.reviews.runs.context;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckProofAccess;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Current check visibility is owned by practices; a captured quote alone grants no access. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CitedSourceAccess {
    private final CheckProofAccess checks;

    public Set<UUID> permitsAll(long workspaceId, Collection<CheckFacts> rows, SourceUsePurpose purpose) {
        return checks.permitsAll(workspaceId, rows, purpose);
    }

    public <T> T asOneRead(long workspaceId, Supplier<T> read) {
        return checks.asOneRead(workspaceId, read);
    }
}
