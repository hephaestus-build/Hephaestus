package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationContent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeGuard;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** The account owns the addresses of its personal messages even after it unlinks Slack. */
@Repository
@WorkspaceAgnostic("Export and erase the account’s own message addresses across its organization")
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@PersonDataStores({"personal_message_delivery", "personal_message_place"})
@ErasesColumns({
    "personal_message_place.account_id",
    "personal_message_place.sender",
    "personal_message_delivery.account_id"
})
public class PersonalMessageData
        implements PersonDataCatalog.ConversationStores,
                ConversationContent,
                ConversationAccountErasure,
                SlackDeliveries,
                WorkspacePurgeGuard {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Workspaces workspaces;
    private final OwnerScope owners;

    private static final String PENDING =
            "d.state='sending' AND d.updated_at+make_interval(secs=>:seconds)>clock_timestamp()";

    @Override
    @Transactional(readOnly = true)
    public SlackDeliveries.Status forAccount(long accountId) {
        owners.ofJob(accountId);
        return Objects.requireNonNull(jdbc.query(
                """
                SELECT d.workspace_id, c.provider_team_id, d.channel, p.native_id AS question, d.native_id AS reply,
                       d.message_id, (%s) AS sending
                FROM personal_message_delivery d
                JOIN personal_message_place p ON p.organization_id=d.organization_id AND p.workspace_id=d.workspace_id
                    AND p.account_id=d.account_id AND p.id=d.place_id
                JOIN active_connection c ON c.workspace_id=d.workspace_id AND c.connection_id=d.connection_id
                    AND c.kind='SLACK'
                WHERE d.organization_id=current_organization() AND d.account_id=:account
                    AND (d.state='sending' OR (d.native_id IS NOT NULL AND d.state<>'removed'))
                ORDER BY d.workspace_id,d.channel,p.native_id,d.message_id
                """.formatted(PENDING), Map.of("account", accountId, "seconds", SEND_LIMIT.toSeconds()), rs -> {
                    var replies = new ArrayList<ExternalDelivery>();
                    boolean sending = false;
                    while (rs.next()) {
                        if (rs.getBoolean("sending")) {
                            sending = true;
                            continue;
                        }
                        String team = Objects.requireNonNull(rs.getString("provider_team_id"));
                        String channel = Objects.requireNonNull(rs.getString("channel"));
                        String reply = rs.getString("reply");
                        String locator = reply == null
                                ? SlackReplyDeletion.possible(
                                        team, channel, Objects.requireNonNull(rs.getString("question")))
                                : SlackReplyDeletion.locator(
                                        team, channel, reply, Objects.requireNonNull(rs.getString("message_id")));
                        replies.add(new ExternalDelivery(rs.getLong("workspace_id"), locator));
                    }
                    return new SlackDeliveries.Status(sending, List.copyOf(replies));
                }));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean sendingInWorkspace(long workspaceId) {
        return sending(workspaceId);
    }

    private boolean sending(long workspaceId) {
        var sending = new AtomicBoolean();
        owners.inWorkspaceJob(
                workspaceId,
                () -> sending.set(Boolean.TRUE.equals(jdbc.queryForObject(
                        """
                SELECT EXISTS(SELECT 1 FROM personal_message_delivery d
                WHERE d.organization_id=current_organization() AND d.workspace_id=:workspace AND (%s))
                """.formatted(PENDING),
                        Map.of("workspace", workspaceId, "seconds", SEND_LIMIT.toSeconds()),
                        Boolean.class))));
        return sending.get();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean sendingInOrganization() {
        return workspaces.allIds().stream().anyMatch(this::sending);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> reasonToWait(long workspaceId) {
        return sending(workspaceId)
                ? Optional.of(
                        "Slack has not confirmed a direct message yet. Wait for the reply before you delete this workspace.")
                : Optional.empty();
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "personal_message_delivery",
                        "personal_message_delivery",
                        "t.account_id = :account",
                        "workspace_id,place_id,message_id,connection_id,channel,state,native_id,updated_at",
                        "organization_id,workspace_id,account_id,message_id",
                        ""),
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "personal_message_place",
                        "personal_message_place",
                        "t.account_id = :account",
                        "id,workspace_id,connection_id,channel,sender,native_id,thread,revision,removed",
                        "organization_id,id",
                        ""));
    }

    /** The portable file omits the Slack identifiers and the internal delivery key. */
    @Override
    @Transactional(readOnly = true)
    public List<Section> sections(long accountId, ObjectMapper writer) {
        var messages = jdbc.query("""
                SELECT p.removed, d.state, d.updated_at
                FROM personal_message_place p
                LEFT JOIN personal_message_delivery d ON d.organization_id=p.organization_id
                  AND d.account_id=p.account_id AND d.workspace_id=p.workspace_id AND d.place_id=p.id
                WHERE p.account_id=:account
                ORDER BY d.updated_at, p.id, d.message_id
                """, Map.of("account", accountId), (rs, row) -> {
            var updated = rs.getTimestamp("updated_at");
            return new Message(
                    rs.getBoolean("removed"), rs.getString("state"), updated == null ? null : updated.toInstant());
        });
        return List.of(new Section(PortableField.PERSONAL_MESSAGES, writer.valueToTree(messages)));
    }

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        // Deleting an address also removes its pending or completed deliveries.
        jdbc.update("DELETE FROM personal_message_place WHERE account_id=:account", Map.of("account", accountId));
    }

    private record Message(
            boolean removed,
            @Nullable String delivery,
            @Nullable Instant updatedAt) {}
}
