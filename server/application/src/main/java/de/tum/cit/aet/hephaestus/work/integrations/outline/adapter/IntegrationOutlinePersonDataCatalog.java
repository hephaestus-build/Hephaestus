package de.tum.cit.aet.hephaestus.work.integrations.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.identity.OutlinePersonSubjects;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({
    "outline_comment_resolver",
    "outline_comment",
    "outline_revision",
    "outline_document",
    "outline_collection",
    "outline_collection_access_source",
    "outline_document_editor",
    "outline_document_collaborator"
})
public class IntegrationOutlinePersonDataCatalog implements PersonDataCatalog.WorkStores {
    private static final String DOCUMENT_OF_PERSON = """
        EXISTS (SELECT 1 FROM
        """ + OutlinePersonSubjects.ROWS + """
        WHERE t.workspace_id=i."workspaceId" AND t.connection_id=i."connectionId" AND
        """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final OutlinePersonSubjects subjects;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new OutlineActivityPersonData(OutlineActivityPersonData.Part.RESOLVER, jdbc, mapper, subjects),
                new OutlineActivityPersonData(OutlineActivityPersonData.Part.COMMENT, jdbc, mapper, subjects),
                new OutlineActivityPersonData(OutlineActivityPersonData.Part.REVISION, jdbc, mapper, subjects),
                personStore(
                        "outline_document",
                        "outline_document",
                        DOCUMENT_OF_PERSON + "t.created_by_subject=i.subject)",
                        "id,workspace_id,connection_id,document_id,collection_id,collection_slug,parent_document_id,title,slug,body_markdown,content_hash,outline_revision,published_at,outline_updated_at,deleted_at,last_materialized_at,created_at,updated_at,created_by_subject,created_by_name,outline_created_at,body_evicted_at,archived_at,version",
                        "created_by_subject=NULL,created_by_name=NULL,version=version+1"),
                personStore(
                        "outline_collection",
                        "outline_collection",
                        DOCUMENT_OF_PERSON + "t.reader_subject=i.subject)",
                        "id,workspace_id,connection_id,collection_id,reader_subject,readers_synced_at",
                        "reader_subject=NULL,version=version+1"),
                personStore(
                        "outline_document_editor",
                        "outline_document",
                        DOCUMENT_OF_PERSON + "t.updated_by_subject=i.subject)",
                        "id,workspace_id,connection_id,document_id,updated_by_subject,updated_by_name,outline_updated_at",
                        "updated_by_subject=NULL,updated_by_name=NULL,version=version+1"),
                new OutlineCollaboratorPersonDataContributor(jdbc, mapper, subjects),
                new OutlineAccessSourcePersonData(jdbc, mapper, subjects));
    }

    // A document is the team's work: an erasure takes the person off it and leaves its title and body readable.
    // Each redaction bumps the row version: a sync write that read the row before the erasure then fails its version
    // check and reads the erased row again, instead of writing the erased columns back.
    private JdbcPersonDataStore personStore(
            String store, String table, String predicate, String columns, String redact) {
        return new JdbcPersonDataStore(jdbc, mapper, store, table, predicate, columns, "id", redact) {
            @Override
            public PersonDataSelection select(PersonScope person) {
                return selectUsing(Map.of("subjects", mapper.writeValueAsString(subjects.of(person))));
            }

            @Override
            public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
                requireRows(selection, select(frozenScope));
            }
        };
    }

    static void requireRows(PersonDataSelection frozen, PersonDataSelection current) {
        if (!Set.copyOf(frozen.rows()).containsAll(current.rows()))
            throw new PersonDataSelectionIncomplete("The frozen erasure is missing Outline person data rows");
    }
}
