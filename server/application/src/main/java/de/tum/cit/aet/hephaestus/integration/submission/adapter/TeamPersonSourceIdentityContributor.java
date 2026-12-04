package de.tum.cit.aet.hephaestus.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceScope;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Owns the person attribution of the items that a project team submitted. The source id is {@code team_item.id}.
 *
 * <p>The work stays with the team: an erasure removes the submitter from a version and keeps the version. So this owner
 * attributes a person only where their own words are read by a review: the submitter of an available version that
 * carries a note shared with review. Between the request of an erasure and the deletion of that note, the review of
 * the item stops. Afterwards the version has no submitter and no note, and nothing is attributed. A blocked submitter is
 * attributed too, but a block restricts no identity. No bean condition: the restriction service has none, and a stored
 * team item must have an owner in every runtime role. The kinds are listed here, not read from the snapshot indexers,
 * because rows outlive a bean. {@code TeamPersonSourceIdentityIntegrationTest} fails when an indexer reads a kind that
 * is not listed.
 *
 * <p>The identities are the account's enabled links, read through {@link AccountIdentityQuery}: a link that was
 * disabled before the erasure began is not attributed.
 */
@Component
@RequiredArgsConstructor
public class TeamPersonSourceIdentityContributor implements PersonSourceIdentityContributor {

    private static final Set<String> KINDS = Set.of("team.board", "team.model");

    private final JdbcTemplate jdbc;
    private final AccountIdentityQuery identities;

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
        var submitters = jdbc.query("""
                SELECT DISTINCT v.submitted_by
                FROM team_item t
                JOIN team_item_version v ON v.item_id = t.id AND v.workspace_id = t.workspace_id
                JOIN team_context c ON c.version_id = v.id AND c.workspace_id = v.workspace_id
                WHERE t.workspace_id = ? AND t.id = ? AND t.kind = ?
                  AND v.state = 'AVAILABLE' AND c.shared_with_review AND v.submitted_by IS NOT NULL
                """, (rs, row) -> rs.getLong(1), workspaceId, sourceId, itemKind);
        return identities.activeLinksForAccounts(submitters).values().stream()
                .flatMap(List::stream)
                .map(link -> PersonIdentity.of(link.providerId(), link.providerUserKey(), link.teamKey()))
                .distinct()
                .toList();
    }
}
