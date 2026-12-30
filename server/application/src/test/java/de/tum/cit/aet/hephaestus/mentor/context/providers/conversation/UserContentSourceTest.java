package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery.AccountSummary;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.spi.ConversationUserCounts;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.spi.ConversationWorkQuery.Reach;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class UserContentSourceTest extends BaseUnitTest {

    @Mock
    AccountSummaryQuery userRepository;

    @Mock
    ConversationWorkQuery queryRepository;

    @Spy
    ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    Clock clock;

    @InjectMocks
    UserContentSource provider;

    @BeforeEach
    void connectedInstance() {
        when(clock.instant()).thenReturn(Instant.parse("2026-03-31T13:20:00Z"));
        lenient().when(queryRepository.reach(1L, 2L)).thenReturn(Reach.READABLE);
    }

    @Test
    void shouldSayUnavailableAndCountNothingWithoutAConnectedInstance() {
        when(userRepository.findAllByIds(List.of(2L))).thenReturn(Map.of(2L, new AccountSummary(2L, "Octo", null)));
        when(queryRepository.reach(1L, 2L)).thenReturn(Reach.NO_INSTANCE);

        JsonNode root = provider.buildPayload(1L, 2L);

        assertThat(root.get("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(root.at("/user/name").asString()).isEqualTo("Octo");
        assertThat(root.has("recentPeriod")).isFalse();
    }

    @Test
    void shouldSayTheWorkIsUnknownAndCountNothingWhenTheAccountIsNotLinked() {
        when(userRepository.findAllByIds(List.of(2L))).thenReturn(Map.of(2L, new AccountSummary(2L, "Octo", null)));
        when(queryRepository.reach(1L, 2L)).thenReturn(Reach.NOT_LINKED);

        JsonNode root = provider.buildPayload(1L, 2L);

        assertThat(root.get("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(root.get("reason").asString()).contains("no linked identity").contains("unknown, not none");
        assertThat(root.has("recentPeriod")).isFalse();
        assertThat(root.has("previousPeriod")).isFalse();
        assertThat(root.has("openWork")).isFalse();
    }

    @Test
    void shouldSayTheCountsAreUnknownWhenAccessChangesBetweenReads() {
        when(userRepository.findAllByIds(List.of(2L))).thenReturn(Map.of(2L, new AccountSummary(2L, "Octo", null)));
        when(queryRepository.fetchUserCounts(
                        eq(1L), eq(2L), any(Instant.class), any(Instant.class), any(Instant.class)))
                .thenReturn(Optional.empty());

        JsonNode root = provider.buildPayload(1L, 2L);

        assertThat(root.get("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(root.get("reason").asString()).isEqualTo("Hephaestus could not read the work counts.");
        assertThat(root.has("recentPeriod")).isFalse();
        assertThat(root.has("previousPeriod")).isFalse();
        assertThat(root.has("openWork")).isFalse();
    }

    @Test
    void writesUserJson() throws Exception {
        when(userRepository.findAllByIds(List.of(2L))).thenReturn(Map.of(2L, new AccountSummary(2L, "Octo", null)));
        when(queryRepository.fetchUserCounts(
                        eq(1L), eq(2L), any(Instant.class), any(Instant.class), any(Instant.class)))
                .thenReturn(Optional.of(new ConversationUserCounts(
                        /* openPRs */ 2L,
                        /* mergedThisWeek */ 5L,
                        /* mergedLastWeek */ 3L,
                        /* openIssues */ 1L,
                        /* reviewsGivenThisWeek */ 8L,
                        /* reviewsGivenLastWeek */ 4L,
                        /* reviewsReceivedThisWeek */ 7L,
                        /* pendingReviewRequests */ 6L,
                        /* unresolvedThreads */ 9L)));

        Map<String, byte[]> files = new HashMap<>();
        provider.contribute(
                new ConversationContextRequest(
                        1L, 2L, UUID.randomUUID(), null, Access.FULL, ConversationContextRequest.Sources.NONE),
                files);

        byte[] bytes = files.get("inputs/context/user.json");
        assertThat(bytes).isNotNull();
        JsonNode root = objectMapper.readTree(bytes);
        assertThat(root.get("user").get("name").asString()).isEqualTo("Octo");
        assertThat(root.at("/openWork/openAuthoredPullRequests").asLong()).isEqualTo(2L);
        assertThat(root.at("/recentPeriod/mergedAuthoredPullRequests").asLong()).isEqualTo(5L);
        assertThat(root.at("/openWork/openAuthoredIssues").asLong()).isEqualTo(1L);
        assertThat(root.at("/recentPeriod/reviewsByYou").asLong()).isEqualTo(8L);
        assertThat(root.at("/recentPeriod/reviewsOnYourPullRequests").asLong()).isEqualTo(7L);
        assertThat(root.at("/openWork/openPullRequestsAwaitingYourReview").asLong())
                .isEqualTo(6L);
        assertThat(root.at("/openWork/unresolvedReviewThreadsOnYourOpenPullRequests")
                        .asLong())
                .isEqualTo(9L);
        assertThat(root.at("/previousPeriod/mergedAuthoredPullRequests").asLong())
                .isEqualTo(3L);
        assertThat(root.at("/previousPeriod/reviewsByYou").asLong()).isEqualTo(4L);
        assertThat(root.toString()).doesNotContain("insights", "suggestedReflectionTopics", "teammates");
    }
}
