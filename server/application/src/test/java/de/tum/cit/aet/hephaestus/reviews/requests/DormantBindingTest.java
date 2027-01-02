package de.tum.cit.aet.hephaestus.reviews.requests;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DormantBindingTest {
    @Test
    void namesEventsAndProvidersWithoutRawKeys() {
        var binding = new DormantBinding(
                1L,
                Set.of(new ItemEventName("github.issue.opened"), new ItemEventName("github.issue.closed")),
                Set.of(IntegrationKind.GITHUB, IntegrationKind.GITLAB));
        assertThat(binding.reason(
                        e -> e.value().endsWith("opened") ? "Opened" : "Closed",
                        p -> IntegrationKind.GITHUB.equals(p) ? "GitHub" : "GitLab"))
                .isEqualTo("Nothing connected to this workspace reports the moments this practice watches for (Closed,"
                        + " Opened). GitHub or GitLab can report them.");
    }

    @Test
    void distinguishesNoProducerFromAnUnconnectedProducer() {
        var binding = new DormantBinding(1L, Set.of(new ItemEventName("github.pull_request.merged")), Set.of());
        assertThat(binding.reason(e -> "Merged", p -> "GitHub"))
                .contains("Nothing that Hephaestus can connect")
                .contains("Merged");
    }
}
