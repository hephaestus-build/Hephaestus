package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's own words in the review discussions of their project teams (ADR 0165). An erasure empties each message
 * and removes the name, and the row keeps its position. The database then redacts every mentor message that rests on
 * one.
 *
 * <p>The store is live: a message written between the preview and the request goes too. It runs before the account
 * store, so a replica that does not know it never completes a request that still needs it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("team_message")
public class TeamMessagePersonDataCatalog implements PersonDataCatalog.MentorStores {

    private static final String PREDICATE = "t.author_account_id=:account";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TeamRedactionLock redaction;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new MessageStore());
    }

    private final class MessageStore extends LiveJdbcPersonDataStore {
        MessageStore() {
            super(
                    jdbc,
                    mapper,
                    "team_message",
                    "team_message",
                    PREDICATE,
                    "id,workspace_id,team_id,thread_id,seq,kind,body,question_closure,created_at",
                    "id,workspace_id",
                    "author_account_id=NULL,body=NULL,question_closure=NULL,redacted_at=clock_timestamp()",
                    -100);
        }

        /**
         * The update locks the person's messages, and its trigger redacts what rests on them, so the team redaction
         * lock comes first (lock_team_redaction): a writer that holds it shared and waits for one of these messages
         * would otherwise deadlock with the trigger. It is taken whenever the person has a message: a test for citers
         * could find none, and then a citer could commit before the update. The pass holds the person-data copy fence,
         * so the wait is bounded: a held lock leaves the step for a later pass.
         */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var bindings = JdbcPersonDataStore.parameters(frozenScope, mapper);
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM team_message t WHERE " + PREDICATE + ")", bindings, Boolean.class)))
                redaction.take(TeamRedactionLock.Taker.TEAM_MESSAGE_ERASURE);
            return eraseIncludingCurrentMatches(selection, bindings);
        }
    }
}
