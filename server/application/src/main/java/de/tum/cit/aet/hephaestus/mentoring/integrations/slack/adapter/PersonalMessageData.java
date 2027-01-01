package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.mentoring.export.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.mentoring.export.ConversationContent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
@RequiredArgsConstructor
@PersonDataStores({"personal_message_delivery", "personal_message_place"})
@ErasesColumns({
    "personal_message_place.account_id",
    "personal_message_place.sender",
    "personal_message_delivery.account_id"
})
public class PersonalMessageData
        implements PersonDataCatalog.ConversationStores, ConversationContent, ConversationAccountErasure {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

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
