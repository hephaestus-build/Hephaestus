package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A project team's guidance that rests on the person's submitted work (ADR 0160). A revision names no person: it rests
 * on the versions that its sources observed, and a version names who submitted it. The submission module owns the
 * versions, so the store asks it for the person's version ids at each step.
 *
 * <p>The store is live and keeps the row: a revision that still holds text and has a source on one of the person's
 * versions loses its text and reads as stale, including revisions written after the preview. The guidance belongs to
 * the team, so the person's records hold no text. The store runs before the version store, which
 * removes the submitter that names the person's versions. The database also removes a revision's text when a version
 * that it rests on ends.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("team_advice_revision")
public class TeamAdvicePersonDataCatalog implements PersonDataCatalog.MentorStores {

    private static final String PREDICATE = "t.text IS NOT NULL AND EXISTS (SELECT 1 FROM team_advice_source s"
            + " WHERE s.revision_id=t.id AND s.workspace_id=t.workspace_id AND s.version_id=ANY(:versions))";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final SubmittedVersions submitted;
    private final TeamRedactionLock redaction;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new GuidanceStore());
    }

    private final class GuidanceStore extends LiveJdbcPersonDataStore {
        GuidanceStore() {
            super(
                    jdbc,
                    mapper,
                    "team_advice_revision",
                    "team_advice_revision",
                    PREDICATE,
                    "id,workspace_id,team_id,advice_id,number,review_id,written_at,stale_at",
                    "id,workspace_id",
                    "text=NULL,stale_at=COALESCE(stale_at,clock_timestamp())",
                    -136);
        }

        @Override
        public PersonDataSelection select(PersonScope scope) {
            return selectUsing(bindings(scope));
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return exportMatchingScope(selection, bindings(frozenScope));
        }

        /**
         * The update locks the revisions itself, so the team redaction lock comes first (lock_team_redaction): only when
         * a revision with text matches, and after no version or result lock, since this step takes none. The pass holds
         * the person-data copy fence, so the wait is bounded: a held lock leaves the step for a later pass.
         */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var bindings = bindings(frozenScope);
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM team_advice_revision t WHERE " + PREDICATE + ")",
                    bindings,
                    Boolean.class))) redaction.take(TeamRedactionLock.Taker.TEAM_GUIDANCE_ERASURE);
            return eraseIncludingCurrentMatches(selection, bindings);
        }

        /** The scope's parameters and the person's version ids; a request without an account has no versions. */
        private Map<String, Object> bindings(PersonScope scope) {
            var bindings = new HashMap<>(JdbcPersonDataStore.parameters(scope, mapper));
            var accountId = scope.accountId();
            List<UUID> versions = accountId == null ? List.of() : submitted.submittedBy(accountId);
            bindings.put("versions", new SqlArrayValue("uuid", versions.toArray()));
            return bindings;
        }
    }
}
