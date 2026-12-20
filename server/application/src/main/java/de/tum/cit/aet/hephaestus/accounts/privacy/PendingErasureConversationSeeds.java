package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ActiveErasureConversationSeeds;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationRedactionSeeds;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads, from each active request's frozen selection and scope, what its remaining conversation steps will redact in one
 * account's conversations: what each step still erases ({@link PersonDataStoreReceipt#stillErases}, #5668).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PendingErasureConversationSeeds implements ActiveErasureConversationSeeds {
    private static final TypeReference<Map<String, PersonDataSelection>> SELECTIONS = new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PersonDataRegistry registry;

    // Joins the caller's transaction: the account export reads it under its source fence.
    @Override
    @Transactional(readOnly = true)
    public ConversationRedactionSeed pendingConversationRedaction(long ownerAccountId) {
        var active = jdbc.query("""
                SELECT scope_json, selections_json, completed_json FROM person_data_request
                WHERE state IN ('ERASING','FAILED') AND selections_json IS NOT NULL
                ORDER BY id
                """, (rs, row) -> new Active(rs.getString(1), rs.getString(2), rs.getString(3)));
        var seed = ConversationRedactionSeed.NONE;
        for (var request : active) {
            var scope = mapper.readValue(Objects.requireNonNull(request.scope()), PersonScope.class);
            var selections = Objects.requireNonNull(mapper.readValue(request.selections(), SELECTIONS));
            var completed = PersonDataStoreReceipt.read(mapper, request.completed());
            for (var store : registry.stores()) {
                var selection = selections.get(store.store());
                var pending =
                        selection == null ? null : PersonDataStoreReceipt.stillErases(store, completed, selection);
                if (store instanceof PersonConversationRedactionSeeds seeds && pending != null)
                    seed = seed.and(seeds.pendingConversationRedaction(pending, scope, ownerAccountId));
            }
        }
        return seed;
    }

    private record Active(String scope, String selections, String completed) {}
}
