package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.Reach;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

// Read personal context for each turn; a formatted cache could retain stale personal data.
@Component
@RequiredArgsConstructor
public class UserContentSource implements ContentSource {

    /** Workspace-relative output key. Whitelisted in {@code ConversationContextKeys#ALLOWED_OUTPUT_KEYS}. */
    public static final String OUTPUT_KEY = OUTPUT_PREFIX + "user.json";

    private final AccountSummaryQuery accounts;
    private final ConversationWorkQuery queryRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Override
    public boolean supports(ConversationContextRequest request) {
        return true;
    }

    @Override
    public boolean required() {
        return false;
    }

    /** Tx-on-contribute / not-on-buildPayload AOP convention documented at {@link ConversationContextKeys}. */
    @Override
    @Transactional(readOnly = true)
    public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
        ObjectNode payload = buildPayload(request.workspaceId(), request.developerId());
        try {
            files.put(OUTPUT_KEY, objectMapper.writeValueAsBytes(payload));
        } catch (JacksonException e) {
            // An ObjectNode of longs/strings is effectively always serializable, so this is defensive only.
            throw new IllegalStateException("Failed to serialize user context", e);
        }
    }

    /** Reads the current bounded context; formatted personal copies are not retained between turns. */
    public ObjectNode buildPayload(Long workspaceId, Long developerId) {
        var account = accounts.findAllByIds(List.of(developerId)).get(developerId);
        if (account == null) throw new EntityNotFoundException("Account", developerId.toString());

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant weekAgo = now.minus(7, ChronoUnit.DAYS);
        Instant twoWeeksAgo = now.minus(14, ChronoUnit.DAYS);

        ObjectNode root = objectMapper.createObjectNode();
        root.putObject("user").put("name", account.displayName());

        Reach reach = queryRepository.reach(workspaceId, developerId);
        ConversationUserCounts counts = reach == Reach.READABLE
                ? queryRepository
                        .fetchUserCounts(workspaceId, developerId, twoWeeksAgo, weekAgo, now)
                        .orElse(null)
                : null;
        if (counts == null) {
            root.put("status", "UNAVAILABLE");
            root.put(
                    "reason",
                    reach == Reach.READABLE ? "Hephaestus could not read the work counts." : reach.unknownReason());
            return root;
        }

        root.put("source", "Stored copy of the workspace's monitored repositories.");
        root.put("coverage", ConversationWorkQuery.CONFIRMED_ONLY);

        addPeriod(root, "recentPeriod", weekAgo, now, counts.mergedThisWeek(), counts.reviewsGivenThisWeek())
                .put("reviewsOnYourPullRequests", counts.reviewsReceivedThisWeek());
        addPeriod(root, "previousPeriod", twoWeeksAgo, weekAgo, counts.mergedLastWeek(), counts.reviewsGivenLastWeek());

        ObjectNode openWork = root.putObject("openWork");
        openWork.put("openAuthoredPullRequests", counts.openPRs());
        openWork.put("openAuthoredIssues", counts.openIssues());
        openWork.put("openPullRequestsAwaitingYourReview", counts.pendingReviewRequests());
        openWork.put("unresolvedReviewThreadsOnYourOpenPullRequests", counts.unresolvedThreads());
        return root;
    }

    private static ObjectNode addPeriod(
            ObjectNode root, String name, Instant start, Instant end, long merged, long reviews) {
        ObjectNode period = root.putObject(name);
        period.put("periodStartAt", start.toString());
        period.put("periodEndAt", end.toString());
        period.put("mergedAuthoredPullRequests", merged);
        period.put("reviewsByYou", reviews);
        return period;
    }
}
