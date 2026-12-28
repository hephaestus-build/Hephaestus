package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationCopySource;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's own Hephaestus conversations are exported and deleted. Hephaestus messages in other people's conversations
 * that showed feedback about the person are redacted. {@link ConversationToolResultCopyPersonDataCatalog} redacts what
 * other people's conversations read of the person's data.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
// The conversation store deletes the person's conversations through OWN_CONVERSATIONS. An entry or a turn references
// its conversation with the conversation's account and cascades on delete, so it goes with them.
@ErasesColumns({"conversation.account_id", "conversation_entry.account_id", "conversation_turn.account_id"})
@PersonDataStores({"conversation_entry_feedback_copy", "conversation_entry", "conversation_turn", "conversation"})
public class ConversationPersonDataCatalog implements PersonDataCatalog.MentorStores {

    /** The person's conversations: the account's main conversations and their threads. */
    static final String OWN_CONVERSATIONS = "SELECT c.id FROM conversation c WHERE c.account_id = :account";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ConversationRedaction redaction;
    private final List<PersonConversationCopySource> copySources;
    private final AgentActions actions;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new ConversationFeedbackCopyPersonDataStore(jdbc, mapper, redaction, copySources, actions),
                new ConversationEntryPersonDataStore(
                        jdbc,
                        mapper,
                        "conversation_entry",
                        "t.kind IN ('USER','ANSWER') AND t.conversation_id IN (" + OWN_CONVERSATIONS + ")",
                        "id,conversation_id,seq,kind,surface,text,vote,slack_ts,slack_post_team_id,"
                                + "slack_post_channel_id,created_at,edited_at,redacted_at",
                        -110,
                        actions),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "conversation_turn",
                        "conversation_turn",
                        "t.conversation_id IN (" + OWN_CONVERSATIONS + ")",
                        "id,conversation_id,surface,status,attempt,page_context,anchors,with_file,created_at,started_at,"
                                + "finished_at",
                        "id",
                        "",
                        -100),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "conversation",
                        "conversation",
                        "t.id IN (" + OWN_CONVERSATIONS + ")",
                        "id,workspace_id,account_id,parent_conversation_id,parent_entry_id,slack_team_id,slack_user_id,"
                                + "slack_channel_id,created_at,last_activity_at,last_read_at",
                        "id",
                        "",
                        -90));
    }
}
