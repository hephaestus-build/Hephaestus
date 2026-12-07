package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceScope;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Owns the person attribution of the items that a project team submitted. The source id is {@code team_item.id}.
 *
 * <p>The work stays with the team: an erasure removes the submitter from a version and keeps the version. So no person
 * is attributed to the item, and an erasure of a submitter never stops the review of the submitted version through
 * this owner, as for a repository or a file of a source host. The erasure of the person who requested a review can
 * still stop the job that this person queued.
 *
 * <p>No review reads a submitter's note ({@code team_context}) today: a capture reads the snapshots and elements of the
 * pinned version. A reader of that note must refuse it while an erasure of {@code team_item_version.submitted_by}
 * runs, by the account's erasure suppression at its own read under the copy fence. An owner that attributed the
 * submitter to the item would stop reviews of versions that carry no note.
 *
 * <p>No bean condition: the restriction service has none, and a stored team item must have an owner in every runtime
 * role. The kinds are listed here, not read from the snapshot indexers, because rows outlive a bean.
 * {@code TeamPersonSourceIdentityIntegrationTest} fails when an indexer reads a kind that is not listed.
 */
@Component
public class TeamPersonSourceIdentityContributor implements PersonSourceIdentityContributor {

    private static final Set<String> KINDS = Set.of("team.board", "team.model");

    @Override
    public PersonSourceScope scope() {
        return PersonSourceScope.TEAM_ITEMS;
    }

    @Override
    public Set<String> itemKinds() {
        return KINDS;
    }

    /** No source: the team keeps its work after an erasure, so a person's erasure has no team item to freeze. */
    @Override
    public List<Long> sourceIds(PersonScope person) {
        return List.of();
    }

    @Override
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long sourceId) {
        if (!KINDS.contains(itemKind)) throw new IllegalArgumentException("Unsupported team item kind");
        return List.of();
    }
}
