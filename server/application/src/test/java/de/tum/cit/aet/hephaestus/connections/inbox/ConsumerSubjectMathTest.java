package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Pure-function tests for {@link ConsumerSubjectMath}. Mirrors the publisher-side coverage
 * in {@code SubjectGrammarRoundTripTest} and pins the consumer-side wildcard shapes that drive
 * provider inbox filter creation.
 */
class ConsumerSubjectMathTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({
        "github.acme.repo.>, github.acme.repo.issues, true",
        "github.acme.repo.>, github.other.repo.issues, false",
        "github.acme.repo.>, github.acme.repo, false",
        "gitlab.?connection.7.>, gitlab.?connection.7.merge_request, true",
        "slack.T1.>, slack.T1.message, true",
        "slack.T1.>, slack.T2.message, false",
        "outline.subscription.>, outline.subscription.documents, true",
        "github.*.repo.issues, github.acme.repo.issues, true"
    })
    void shouldMatchOnlySubjectsInTheCurrentSubscription(String filter, String subject, boolean expected) {
        assertThat(ConsumerSubjectMath.matchesFilter(filter, subject)).isEqualTo(expected);
    }

    @Nested
    @DisplayName("repositoryFilter / organizationFilter")
    class FilterShapes {

        @Test
        void repositoryFilterForGitHubAppendsWildcardSuffix() {
            assertThat(ConsumerSubjectMath.repositoryFilter("github", "ls1intum/Artemis"))
                    .isEqualTo("github.ls1intum.Artemis.>");
        }

        @Test
        void connectionFilterNamesTheConnectionNotAPath() {
            assertThat(ConsumerSubjectMath.connectionFilter("gitlab", 7L)).isEqualTo("gitlab.?connection.7.>");
        }

        @Test
        void organizationFilterPlacesPlaceholderInRepoSlot() {
            assertThat(ConsumerSubjectMath.organizationFilter("github", "ls1intum"))
                    .isEqualTo("github.ls1intum.?.>");
        }
    }

    @Nested
    class PrefixToKind {

        @Test
        void shouldReadEveryKindFromTheFirstTokenOfItsSubjects() {
            for (var kind : IntegrationKind.values()) {
                assertThat(ConsumerSubjectMath.kindFromSubjectPrefix(kind.name().toLowerCase(Locale.ROOT) + ".a.b"))
                        .contains(kind);
            }
        }

        @Test
        void recognisesKnownKindsCaseInsensitively() {
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix("github.acme.foo.issues"))
                    .contains(IntegrationKind.GITHUB);
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix("GitLab.x.y.z"))
                    .contains(IntegrationKind.GITLAB);
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix("SLACK.t.c.message"))
                    .contains(IntegrationKind.SLACK);
        }

        @Test
        void unknownPrefixReturnsEmpty() {
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix("bitbucket.repo.event"))
                    .isEmpty();
        }

        @Test
        void singleTokenSubjectIsRejected() {
            // No dot means we can't isolate a prefix; this is a malformed subject, not a
            // missing-handler case. Returning empty rather than guessing is the safer
            // behaviour at the consumer's edge.
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix("github")).isEmpty();
        }

        @Test
        void nullBlankAndLeadingDotAllReturnEmpty() {
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix(null)).isEmpty();
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix("")).isEmpty();
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix("   ")).isEmpty();
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix(".github.x")).isEmpty();
        }
    }

    @Nested
    class SubscriptionFilter {

        @Test
        void wrapsSubscriptionIdInAWildcardFilter() {
            assertThat(ConsumerSubjectMath.subscriptionFilter("outline", "sub-abc"))
                    .isEqualTo("outline.sub-abc.>");
        }

        @Test
        void rejectsBlankSubscriptionId() {
            assertThatThrownBy(() -> ConsumerSubjectMath.subscriptionFilter("outline", "  "))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void outlinePrefixResolvesToKind() {
            assertThat(ConsumerSubjectMath.kindFromSubjectPrefix("outline.sub.documents~update"))
                    .contains(IntegrationKind.OUTLINE);
        }
    }
}
