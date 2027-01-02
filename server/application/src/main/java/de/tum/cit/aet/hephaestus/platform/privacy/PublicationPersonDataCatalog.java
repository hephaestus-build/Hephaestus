package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.CommandPublication;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("event_publication")
public class PublicationPersonDataCatalog implements PersonDataCatalog.AccountStores {
    /** The role-change notices that name the person. One to somebody else stays, without the person's ids. */
    private static final String PUBLICATION_NAMING_PERSON = """
        (t.serialized_event::jsonb #>> '{change,accountId}' = CAST(:account AS text)
         OR t.serialized_event::jsonb #>> '{change,actorAccountId}' = CAST(:account AS text))
        """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final CommandPublication command;

    @Override
    public List<PersonDataContributor> contributors() {
        /*
         * The stored events that go with the person: addressed to their account, about their exact identity, or a review
         * command that they wrote. The command names its author by provider and native id only, so an identity with a team
         * is never its author. The registry stores the fully qualified event class name.
         */
        String ofPerson = """
            (t.serialized_event::jsonb ->> 'accountId' = CAST(:account AS text)
             OR t.serialized_event::jsonb ->> 'recipientAccountId' = CAST(:account AS text)
             OR EXISTS (
                SELECT 1 FROM jsonb_array_elements(CAST(:identities AS jsonb)) AS identity(value)
                WHERE identity.value = t.serialized_event::jsonb -> 'subjectIdentity'
             )
             OR (t.event_type = '%s' AND EXISTS (
                SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))
                    AS author("serverId" text, subject text, "teamId" text)
                WHERE author."serverId" = t.serialized_event::jsonb ->> 'serverId'
                  AND author.subject = t.serialized_event::jsonb ->> 'authorNativeId'
                  AND author."teamId" IS NULL
             )))
            """.formatted(command.eventType().getName());
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "event_publication",
                        "event_publication",
                        ofPerson + " OR " + PUBLICATION_NAMING_PERSON,
                        "id,event_type,publication_date,completion_date,status",
                        "id",
                        "") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        var bindings = parameters(frozenScope, mapper);
                        int removed = jdbc.update("DELETE FROM event_publication t WHERE " + ofPerson, bindings);
                        int anonymized = jdbc.update("""
                            UPDATE event_publication t SET serialized_event = jsonb_set(t.serialized_event::jsonb,
                                '{change}', redact_role_change(t.serialized_event::jsonb -> 'change', :account))::text
                            WHERE
                            """ + PUBLICATION_NAMING_PERSON, bindings);
                        return (long) removed + anonymized;
                    }
                });
    }
}
