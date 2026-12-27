package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Policy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationRedactionSeeds;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ActiveErasureConversationSeeds;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads, from each active request's frozen selection and scope, what its remaining conversation steps will redact in one
 * account's conversations: what each step still erases ({@link Policy#stillErases}, #5668).
 */
@Component
@ConditionalOnServerRole
class PendingErasureConversationSeeds implements ActiveErasureConversationSeeds {
    private final ErasureRequestRows requests;
    private final OwnedStores stores;
    private final Map<String, Policy> policies;

    PendingErasureConversationSeeds(
            ErasureRequestRows requests,
            PersonDataCatalog.MentorStores[] catalogs,
            PracticesPersonDataCatalog practices) {
        this.requests = requests;
        stores = OwnedStores.of(
                Stream.concat(Stream.of(catalogs), Stream.of(practices)).toArray(PersonDataCatalog[]::new));
        policies = stores.policies();
    }

    // Joins the caller's transaction: the account export reads it under its source fence.
    @Override
    @Transactional(readOnly = true)
    public ConversationRedactionSeed pendingConversationRedaction(long ownerAccountId) {
        var seed = ConversationRedactionSeed.NONE;
        for (var request : requests.unfinished())
            for (var store : stores.stores().values()) {
                var selection = request.selections().get(store.store());
                if (selection == null || !(store instanceof PersonConversationRedactionSeeds seeds)) continue;
                var pending = Objects.requireNonNull(policies.get(store.store()))
                        .stillErases(selection, request.completed().contains(store.store()));
                if (pending != null)
                    seed = seed.and(seeds.pendingConversationRedaction(pending, request.scope(), ownerAccountId));
            }
        return seed;
    }
}
