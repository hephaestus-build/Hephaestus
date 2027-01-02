package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCause;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewQuestion;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * No person asks for another look, so the AI choices of the people of the work decide, as for a review that an event
 * starts. The gate, the budget and the state of the workspace apply as for every requested review.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionReviews implements AnotherLook {
    /** Each look reads the whole item again, and its result can lead the session to the next question. */
    static final int LOOKS_PER_REVISION = 3;

    private static final String NOT_REVIEWED = "No practice reviews this item now.";
    private static final String UNREADABLE = "Hephaestus cannot read the item now.";
    private static final String ENDED =
            "Something that this question can rest on was removed. Look at the item again, and ask again if you still need it.";

    /** An erasure ended the question while it was on its way. */
    private static final class QuestionEnded extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private final ReviewRepository reviews;
    private final ProductItemQuery items;
    private final ReviewService service;
    private final ReviewRequestTransactions transactions;
    private final ReviewTermination termination;
    private final PinnedEvidence evidence;
    private final ItemDescriptorRegistry descriptors;

    @Override
    public Answer request(Look look, BooleanSupplier stands) {
        if (look.question().length() > ReviewQuestion.MAX_LENGTH)
            return new Answer.Refused("The question is too long. Ask one short question.");
        var key = key(look);
        // The first answer to this call can be lost. The item can have a newer revision since.
        var prior = reviews.findByWorkspaceIdAndRequestKey(look.workspace(), key);
        if (prior.isPresent()) return new Answer.Asked(prior.orElseThrow().getId());
        ItemSnapshot pinned;
        try {
            var item = items.require(look.workspace(), look.item());
            // A board is reviewed at a version that a person sent.
            if (item.kind().isCapturedWork()) return new Answer.Refused(NOT_REVIEWED);
            pinned = items.pin(item, null);
        } catch (EntityNotFoundException gone) {
            throw new SecurityException(gone);
        } catch (ItemCaptureException unavailable) {
            return new Answer.Refused(UNREADABLE);
        }
        String current = pinned.version().value();
        boolean matches = switch (look.revision()) {
            case null -> true;
            case Revision.Reviewed(ItemVersion version) -> version.value().equals(current);
            case Revision.Observed(var version) ->
                version.equals(descriptors.require(pinned.item().kind()).providerVersion(pinned.version()));
        };
        if (!matches)
            return new Answer.Refused(
                    "The item has a newer revision, %s. Read its results before you ask about it.".formatted(current));
        try {
            return new Answer.Asked(service.request(ReviewRequest.builder()
                    .workspaceId(look.workspace())
                    .itemId(look.item())
                    .kind(ReviewKind.ITEM)
                    .version(pinned.version())
                    .origin(ReviewOrigin.REQUEST)
                    .requestKey(key)
                    .requestDigest(new CanonicalDigest()
                            .add(Long.toString(look.item()))
                            .add(current)
                            .add(look.question())
                            .hex())
                    .practiceIds(List.of())
                    .cause(new ReviewCause(ReviewCause.Source.SESSION, look.session(), look.root()))
                    .question(new ReviewQuestion(look.question(), List.of()))
                    .guard(() -> {
                        if (!stands.getAsBoolean()) throw new QuestionEnded();
                    })
                    .build()));
        } catch (QuestionEnded ended) {
            return new Answer.Refused(ENDED);
        } catch (ReviewRequestRejected rejected) {
            return new Answer.Refused(
                    switch (rejected.reason()) {
                        case LOOKS_USED ->
                            "Hephaestus already took %d looks at this revision. Decide on what their results say."
                                    .formatted(LOOKS_PER_REVISION);
                        case ITEM_INELIGIBLE -> NOT_REVIEWED;
                        default -> "A review cannot start now. Go on without it.";
                    });
        } catch (ItemCaptureException unavailable) {
            return new Answer.Refused(UNREADABLE);
        }
    }

    @Override
    public void eraseQuestions(long workspaceId, Instant from, Instant to) {
        transactions.writeOfWorkspace(workspaceId, () -> {
            var asked = reviews.askedBySessions(workspaceId, from, to);
            if (asked.isEmpty()) return asked;
            for (var id : asked) termination.cancel(workspaceId, id);
            reviews.eraseQuestions(workspaceId, asked);
            evidence.erase(workspaceId, asked);
            return asked;
        });
    }

    private static UUID key(Look look) {
        var call = new CanonicalDigest()
                .add(look.session())
                .add(look.key())
                .addNullable(
                        switch (look.revision()) {
                            case null -> null;
                            case Revision.Reviewed(ItemVersion version) -> "review:" + version.value();
                            case Revision.Observed(var version) -> "provider:" + version.value();
                        })
                .add(look.question())
                .hex();
        return UUID.nameUUIDFromBytes(call.getBytes(StandardCharsets.UTF_8));
    }
}
