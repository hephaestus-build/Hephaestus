package de.tum.cit.aet.hephaestus.work.activity.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.ActivityFact;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"activity_event", "activity_automation", "activity_publication"})
public class ActivityPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "activity_publication",
                        "event_publication",
                        "t.event_type='" + ActivityFact.class.getName() + "' AND (" + """
                (t.serialized_event::jsonb->>'actorId')::bigint = ANY(:users)
                OR (t.serialized_event::jsonb->>'actorId' IS NULL AND (
                    (t.serialized_event::jsonb->>'targetType'='COMMIT' AND
                        (t.serialized_event::jsonb->>'targetId')::bigint IN (
                            SELECT id FROM git_commit WHERE author_id=ANY(:users)
                            UNION SELECT commit_id FROM commit_contributor WHERE user_id=ANY(:users) AND role IN ('AUTHOR','CO_AUTHOR')))
                    OR (t.serialized_event::jsonb->>'targetType' IN ('ISSUE','PULL_REQUEST') AND
                        (t.serialized_event::jsonb->>'targetId')::bigint IN (SELECT id FROM issue WHERE author_id=ANY(:users)))
                    OR (t.serialized_event::jsonb->>'targetType'='ISSUE_COMMENT' AND
                        (t.serialized_event::jsonb->>'targetId')::bigint IN (SELECT id FROM issue_comment WHERE author_id=ANY(:users)))
                    OR (t.serialized_event::jsonb->>'targetType'='REVIEW' AND
                        (t.serialized_event::jsonb->>'targetId')::bigint IN (SELECT id FROM pull_request_review WHERE author_id=ANY(:users)))
                    OR (t.serialized_event::jsonb->>'targetType'='REVIEW_COMMENT' AND
                        (t.serialized_event::jsonb->>'targetId')::bigint IN (SELECT id FROM pull_request_review_comment WHERE author_id=ANY(:users)))
                )))
                """,
                        "id,event_type,publication_date,completion_date,status",
                        "id",
                        "",
                        -250),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "activity_automation",
                        "activity_automation",
                        "t.user_id = ANY(:users)",
                        "workspace_id,user_id",
                        "workspace_id,user_id",
                        "",
                        -60),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "activity_event",
                        "activity_event",
                        """
                t.actor_id = ANY(:users) OR (t.actor_id IS NULL AND (
                    (t.target_type='commit' AND t.target_id IN (
                        SELECT id FROM git_commit WHERE author_id=ANY(:users)
                        UNION SELECT commit_id FROM commit_contributor WHERE user_id=ANY(:users) AND role IN ('AUTHOR','CO_AUTHOR')))
                    OR (t.target_type IN ('issue','pull_request') AND t.target_id IN (
                        SELECT id FROM issue WHERE author_id=ANY(:users)))
                    OR (t.target_type='issue_comment' AND t.target_id IN (
                        SELECT id FROM issue_comment WHERE author_id=ANY(:users)))
                    OR (t.target_type='review' AND t.target_id IN (
                        SELECT id FROM pull_request_review WHERE author_id=ANY(:users)))
                    OR (t.target_type='review_comment' AND t.target_id IN (
                        SELECT id FROM pull_request_review_comment WHERE author_id=ANY(:users)))
                ))
                """,
                        "id,event_key,event_type,occurred_at,actor_id,workspace_id,repository_id,target_type,target_id,ingested_at",
                        "id",
                        "",
                        -50) {
                    // While an erasure waits, a corrected commit link can give a selected event to another person.
                    // That event stays. An event whose actor was only cleared can still be the erased person's.
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        return eraseSelectedWhere(
                                selection, frozenScope, "t.actor_id IS NULL OR t.actor_id = ANY(:users)");
                    }
                });
    }
}
