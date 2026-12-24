package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.CopiedIdentityMatch;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's own copied identities on review items, or on feedback. They are selected by the person's exact provider
 * identity, never by the jobs that copied them, so an export holds no other person's identity
 * ({@link CopiedIdentityMatch}). A result or feedback that only names the person stays without its row, also one that
 * was recorded after the selection.
 */
final class CopiedIdentityPersonDataStore extends CopyingPersonDataStore {
    CopiedIdentityPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonBindings bindings,
            String table,
            String owner,
            int order) {
        super(
                jdbc,
                mapper,
                bindings,
                table,
                table,
                "EXISTS(SELECT 1 FROM " + table + " copy"
                        + " JOIN jsonb_array_elements(CAST(:copies AS jsonb)) person ON " + CopiedIdentityMatch.PERSON
                        + " WHERE copy.id = t.id)",
                "id,workspace_id," + owner + ",provider_type,provider_origin,subject,team_id,only_named",
                "id,workspace_id",
                "",
                order);
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return eraseIncludingCurrentMatches(selection, bindings(frozenScope));
    }
}
