package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Due;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWoken;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionNotMet;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A session reads what is due itself, so which sessions were woken is the whole state. */
@Tag("integration")
class RecurringProblemsFoundIntegrationTest
        implements IdempotentListenerIntegrationTest<RecurringProblems, CriterionNotMet> {
    private final RecurringFeedbackTexts texts = mock(RecurringFeedbackTexts.class);
    private final Set<String> woken = new TreeSet<>();
    private long person;

    @Override
    public Events<CriterionNotMet> newEvents() {
        person++;
        when(texts.due(11, person))
                .thenReturn(List.of(new Due(UUID.randomUUID(), "Tests", "Is it tested?", List.of())));
        return new Events<>(
                new CriterionNotMet(11, person, 1, UUID.randomUUID()),
                new CriterionNotMet(11, person, 2, UUID.randomUUID()));
    }

    @Override
    public void deliver(CriterionNotMet event) {
        new RecurringProblems(
                        texts,
                        wake -> woken.add(((SessionWoken) wake).session()),
                        new TransactionTemplate(mock(PlatformTransactionManager.class)))
                .found(event);
    }

    @Override
    public Object stateAfter(Events<CriterionNotMet> events) {
        return woken.contains("personal:11/" + events.first().accountId());
    }

    @Test
    void shouldWakeThePersonOnlyWhenSomethingIsDue() {
        deliver(new CriterionNotMet(11, 99, 1, UUID.randomUUID()));
        assertThat(woken).isEmpty();
        deliver(newEvents().first());
        assertThat(woken).containsExactly("personal:11/" + person);
    }

    @Test
    void shouldWakeThePersonWhenAToolCannotSayNowWhatIsDue() {
        when(texts.due(11, 98))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "The tool does not answer."));
        deliver(new CriterionNotMet(11, 98, 1, UUID.randomUUID()));
        assertThat(woken).containsExactly("personal:11/98");
    }
}
