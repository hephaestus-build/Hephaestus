package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemWriterSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * The people who wrote a work and whose AI choice keeps it from every review model, also from a practice about somebody
 * else or about nobody. Planning asks about every ready model before it selects. Each attempt asks about its own model
 * before it captures the work, because a review can wait for days. No AI and In-house refuse here alike, so nobody can tell them apart (ADR 0125 decision 1).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewWriters {
    private final PersonIdentityResolver identities;
    private final ReviewModelBindings bindings;

    /**
     * The accounts of the refusing writers. Empty when none refuses, or when somebody else also wrote a part of the work.
     * It fails as {@link ItemWriterSource#hasOtherWriters} does.
     */
    Set<Long> refusing(ItemSource source, ItemSnapshot work) {
        long workspaceId = work.item().workspaceId();
        return refusing(source, work, account -> bindings.choiceExcludesReadyModel(workspaceId, List.of(account)));
    }

    /** {@link #refusing(ItemSource, ItemSnapshot)}, for the accounts whose choice {@code refuses}. */
    public Set<Long> refusing(ItemSource source, ItemSnapshot work, LongPredicate refuses) {
        var writers = new HashSet<PersonIdentity>();
        var refusing = new HashSet<Long>();
        for (var holder : work.roles()) {
            if (!holder.human() || holder.role() != writerRole(work)) continue;
            for (long account : accounts(holder)) {
                if (!refuses.test(account)) continue;
                writers.add(holder.identity());
                refusing.add(account);
            }
        }
        if (refusing.isEmpty()) return Set.of();
        return source instanceof ItemWriterSource named && named.hasOtherWriters(work, writers)
                ? Set.of()
                : Set.copyOf(refusing);
    }

    /** The reviewer wrote a submitted review. Any other item is its author's work. */
    static AboutRole writerRole(ItemSnapshot work) {
        return isReview(work.item().kind()) ? AboutRole.REVIEWER : AboutRole.AUTHOR;
    }

    static boolean isReview(ItemKind kind) {
        return kind.value().equals("scm.pull_request_review");
    }

    /** Also through a link that the person disconnected: the work is still theirs. */
    private List<Long> accounts(RoleHolder writer) {
        try {
            return Stream.concat(
                            identities.accountFor(writer.identity()).stream(),
                            identities.accountsAtOtherAddresses(writer.identity()).stream())
                    .distinct()
                    .toList();
        } catch (ResponseStatusException conflict) {
            // Links to more than one account name no writer. The capture refuses such a person itself.
            if (conflict.getStatusCode().value() == HttpStatus.CONFLICT.value()) return List.of();
            throw conflict;
        }
    }
}
