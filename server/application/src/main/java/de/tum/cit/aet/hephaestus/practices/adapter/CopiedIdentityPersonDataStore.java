package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's own copied identities on review items, or on feedback. They are selected by the person's exact provider
 * identity, never by the jobs that copied them, so an export holds no other person's identity
 * ({@link CopiedIdentityMatch}).
 */
final class CopiedIdentityPersonDataStore extends CopyingPersonDataStore {
    CopiedIdentityPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonIdentityResolver identities,
            String table,
            String owner,
            int order) {
        super(
                jdbc,
                mapper,
                identities,
                table,
                table,
                "EXISTS(SELECT 1 FROM " + table + " copy"
                        + " JOIN jsonb_array_elements(CAST(:copies AS jsonb)) person ON " + CopiedIdentityMatch.PERSON
                        + " WHERE copy.id = t.id)",
                "id,workspace_id," + owner + ",provider_type,provider_origin,subject,team_id",
                "id,workspace_id",
                "",
                order);
    }
}
