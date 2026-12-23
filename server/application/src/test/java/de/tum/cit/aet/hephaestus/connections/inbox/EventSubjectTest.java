package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** The provider that the first token of a subject names. {@code SubjectGrammarRoundTripTest} covers the rest of it. */
class EventSubjectTest extends BaseUnitTest {

    @Test
    void shouldReadEveryKindFromTheFirstTokenOfItsSubjects() {
        for (var kind : IntegrationKind.values()) {
            assertThat(EventSubject.kindFromSubjectPrefix(kind.name().toLowerCase(Locale.ROOT) + ".a.b"))
                    .contains(kind);
        }
    }

    @Test
    void recognisesKnownKindsCaseInsensitively() {
        assertThat(EventSubject.kindFromSubjectPrefix("github.acme.foo.issues")).contains(IntegrationKind.GITHUB);
        assertThat(EventSubject.kindFromSubjectPrefix("GitLab.x.y.z")).contains(IntegrationKind.GITLAB);
        assertThat(EventSubject.kindFromSubjectPrefix("SLACK.t.c.message")).contains(IntegrationKind.SLACK);
    }

    @Test
    void unknownPrefixReturnsEmpty() {
        assertThat(EventSubject.kindFromSubjectPrefix("bitbucket.repo.event")).isEmpty();
    }

    @Test
    void singleTokenSubjectIsRejected() {
        // No dot means we can't isolate a prefix; this is a malformed subject, not a
        // missing-handler case. Returning empty rather than guessing is the safer
        // behaviour at the consumer's edge.
        assertThat(EventSubject.kindFromSubjectPrefix("github")).isEmpty();
    }

    @Test
    void nullBlankAndLeadingDotAllReturnEmpty() {
        assertThat(EventSubject.kindFromSubjectPrefix(null)).isEmpty();
        assertThat(EventSubject.kindFromSubjectPrefix("")).isEmpty();
        assertThat(EventSubject.kindFromSubjectPrefix("   ")).isEmpty();
        assertThat(EventSubject.kindFromSubjectPrefix(".github.x")).isEmpty();
    }
}
