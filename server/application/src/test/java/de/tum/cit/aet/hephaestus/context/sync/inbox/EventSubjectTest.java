package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** The provider that the first token of a subject names. {@code SubjectGrammarRoundTripTest} covers the rest of it. */
class EventSubjectTest extends BaseUnitTest {

    private final ProviderEventSubjects subjects = EventTraceContexts.subjects();

    @Test
    void shouldReadEveryKindFromTheFirstTokenOfItsSubjects() {
        for (var kind : subjects.kinds()) {
            assertThat(subjects.toolOf(kind.name().toLowerCase(Locale.ROOT) + ".a.b"))
                    .contains(kind);
        }
    }

    @Test
    void recognisesKnownKindsCaseInsensitively() {
        assertThat(subjects.toolOf("github.acme.foo.issues")).contains(IntegrationKind.GITHUB);
        assertThat(subjects.toolOf("GitLab.x.y.z")).contains(IntegrationKind.GITLAB);
        assertThat(subjects.toolOf("SLACK.t.c.message")).contains(IntegrationKind.SLACK);
    }

    @Test
    void unknownPrefixReturnsEmpty() {
        assertThat(subjects.toolOf("bitbucket.repo.event")).isEmpty();
    }

    @Test
    void singleTokenSubjectIsRejected() {
        // No dot means we can't isolate a prefix; this is a malformed subject, not a
        // missing-handler case. Returning empty rather than guessing is the safer
        // behaviour at the consumer's edge.
        assertThat(subjects.toolOf("github")).isEmpty();
    }

    @Test
    void nullBlankAndLeadingDotAllReturnEmpty() {
        assertThat(subjects.toolOf(null)).isEmpty();
        assertThat(subjects.toolOf("")).isEmpty();
        assertThat(subjects.toolOf("   ")).isEmpty();
        assertThat(subjects.toolOf(".github.x")).isEmpty();
    }
}
