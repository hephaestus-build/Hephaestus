package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemChecks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the checks from the record that capture writes, so a practice that waits for them runs on the evidence it will
 * read. Only GitHub's runs are read, so a GitLab merge request reports none: its pipeline is no review evidence yet.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PullRequestChecksSource implements ItemChecksSource {
    private final StoredWorkReader stored;
    private final ScmItemAccess items;
    private final ScmRetainedOccasionEvidence occasionEvidence;

    @Override
    public ItemKind kind() {
        return ScmItemEvents.PULL_REQUEST;
    }

    @Override
    public SourceKind source() {
        return PullRequestChecksRecord.KIND;
    }

    /** Runs after the review pinned the item, which checked current access to it. */
    @Override
    @Transactional(readOnly = true)
    public ItemChecks checks(ItemSnapshot pinned, @Nullable UUID eventId) {
        var integration = pinned.integration();
        if (integration == null || !IntegrationKind.GITHUB.equals(integration.kind())) return ItemChecks.NONE_REPORTED;
        var item = pinned.item();
        var checks = eventId != null
                ? PullRequestChecksRecord.retained(
                        occasionEvidence.occasion(item, eventId).record())
                : stored.change(items.rowId(item))
                        .map(change ->
                                change.checksOf(Objects.requireNonNull(change.head(), "A pinned change has a head")))
                        .orElse(null);
        return checks == null ? ItemChecks.NONE_REPORTED : PullRequestChecksRecord.readiness(checks);
    }
}
