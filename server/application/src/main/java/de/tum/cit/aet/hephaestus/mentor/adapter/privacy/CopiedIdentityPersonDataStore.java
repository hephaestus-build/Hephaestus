package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.CopiedIdentityMatch;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's own copied identities on review items, or on feedback. They are selected by the person's exact provider
 * identity, never by the jobs that copied them, so an export holds no other person's identity
 * ({@link CopiedIdentityMatch}). A result or feedback that only names the person stays without its row, also when
 * that row came after the selection. {@code ownColumns} are those that only this one of the two tables has.
 */
final class CopiedIdentityPersonDataStore extends CopyingPersonDataStore {
    private final NamedParameterJdbcTemplate jdbc;
    private final String table;

    CopiedIdentityPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonBindings bindings,
            String table,
            String ownColumns,
            int order) {
        super(
                jdbc,
                mapper,
                bindings,
                table,
                table,
                ofThePerson(table),
                "id,workspace_id," + ownColumns + ",provider_type,provider_origin,subject,team_id,only_named",
                "id,workspace_id",
                "",
                order);
        this.jdbc = jdbc;
        this.table = table;
    }

    private static String ofThePerson(String table) {
        return "EXISTS(SELECT 1 FROM " + table + " copy"
                + " JOIN jsonb_array_elements(CAST(:copies AS jsonb)) person ON " + CopiedIdentityMatch.PERSON
                + " WHERE copy.id = t.id)";
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        // A later row with words stays with its text, so that another erasure still finds both.
        return super.erase(selection, frozenScope)
                + jdbc.update(
                        "DELETE FROM " + table + " t WHERE t.only_named AND " + ofThePerson(table),
                        bindings(frozenScope));
    }
}
