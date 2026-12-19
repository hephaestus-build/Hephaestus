package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonConversationCopySource;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The person's own Hephaestus conversations are exported and deleted. Copies of the person's data in other people's
 * conversations are redacted: feedback Hephaestus showed about the person, and tool results that read the person's data.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
// The conversation store deletes the person's conversations through OWN_CONVERSATIONS. An entry or a turn references
// its conversation with the conversation's account and cascades on delete, so it goes with them.
// The two support-share stores delete the person's shares and the shares addressed to them.
@ErasesColumns({
    "conversation.account_id",
    "conversation_entry.account_id",
    "conversation_turn.account_id",
    "support_share.account_id",
    "support_share.recipient_account_id"
})
@PersonDataStores({
    ConversationEntryRepository.COPIES_PERSON_DATA_STORE,
    "conversation_entry_feedback_copy",
    "conversation_entry",
    "conversation_turn",
    "conversation",
    ConversationPersonDataCatalog.SUPPORT_SHARE,
    ConversationPersonDataCatalog.SUPPORT_SHARE_RECEIVED
})
public class ConversationPersonDataCatalog implements PersonDataCatalog {

    /** The person's conversations: the account's main conversations and their threads. */
    static final String OWN_CONVERSATIONS = "SELECT c.id FROM conversation c WHERE c.account_id = :account";

    static final String SUPPORT_SHARE = "support_share";
    static final String SUPPORT_SHARE_RECEIVED = "support_share_received";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ConversationRedaction redaction;
    private final List<PersonConversationCopySource> copySources;
    private final ConversationContextChanges contextChanges;
    private final ConversationContextFence contextFence;
    private final ConversationSandboxCopies sandboxCopies;
    private final WorkspaceMemberships memberships;
    private final Optional<OutlinePersonCopyScope> outline;
    private final ConversationBasis basis;
    private final AgentActions actions;

    /**
     * The rows {@code rows}, as {@code t}, in the person's own conversations, each read as the JSON text {@code row}.
     * {@link ConversationSlackReplyLocators} lists the person's own Slack answers with it.
     */
    List<JsonNode> ownRows(String row, String rows, long accountId) {
        return jdbc.query(
                "SELECT " + row + " FROM " + rows + " WHERE t.conversation_id IN (" + OWN_CONVERSATIONS
                        + ") ORDER BY t.workspace_id,t.created_at,t.id",
                Map.of("account", accountId),
                (rs, n) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new ConversationToolResultCopyPersonDataStore(
                        jdbc,
                        mapper,
                        redaction,
                        contextChanges,
                        contextFence,
                        sandboxCopies,
                        memberships,
                        outline,
                        basis),
                new ConversationFeedbackCopyPersonDataStore(jdbc, mapper, redaction, copySources, actions),
                new ConversationEntryPersonDataStore(
                        jdbc,
                        mapper,
                        "conversation_entry",
                        "t.kind IN ('USER','ANSWER','DIGEST') AND t.conversation_id IN (" + OWN_CONVERSATIONS + ")",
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
                        "id,conversation_id,surface,status,attempt,page_context,anchors,created_at,started_at,finished_at",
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
                        -90),
                // A support share holds no text: ids, times and a digest. An account stays as a tombstone, so its
                // foreign keys never cascade. Both stores are live: a share created after the preview is erased too,
                // and the preview's keys still decide what an export of the request shows. They run just before the
                // account store (1000), the last point at which a new share can still name the person.
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        SUPPORT_SHARE,
                        "support_share",
                        "t.account_id = :account",
                        "id,recipient_account_id,workspace_id,turn_id,text_digest,created_at,expires_at,revoked_at,"
                                + "read_count,last_read_at",
                        "id",
                        "",
                        990),
                // A share that another person addressed to the person names its sharer: the export shows only when.
                // A share to oneself is the person's own, in the store above.
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        SUPPORT_SHARE_RECEIVED,
                        "support_share",
                        "t.recipient_account_id = :account AND t.account_id <> :account",
                        "id,created_at,expires_at",
                        "id",
                        "",
                        995));
    }
}
