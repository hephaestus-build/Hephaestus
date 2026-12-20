package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

class PersonSourceOwnerInventoryTest extends BaseUnitTest {
    /**
     * Nobody can tell whom a source of an unowned kind names, so all of its sources are withheld. The log names the kind
     * and no source, once for each kind however often a read asks, and the read neither throws nor asks the database
     * about a person.
     */
    @Test
    void shouldSuppressEverySourceAndLogOnlyTheKindWhenNoOwnerAttributesTheKind() {
        var jdbc = mock(JdbcTemplate.class);
        var owner = mock(PersonSourceIdentityContributor.class);
        when(owner.itemKinds()).thenReturn(Set.of("chat.thread"));
        var service = new IdentityRestrictionService(
                jdbc, List.of(owner), mock(PersonDataCopyFence.class), (kind, refs) -> {});
        var appender = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger(IdentityRestrictionService.class);
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(service.suppressedSources(1L, "team.unowned", List.of(731L, 732L)))
                    .containsExactlyInAnyOrder(731L, 732L);
            assertThat(service.isSourceSuppressed(1L, "team.unowned", 733L)).isTrue();
            assertThat(service.sourceSuppression(1L, "team.unowned", 734L))
                    .as("the cause names no person: nothing was erased")
                    .isEqualTo(SourceSuppression.ATTRIBUTION_UNKNOWN);
            assertThat(service.isSourceSuppressed(1L, "team.retired", 735L)).isTrue();
            assertThat(service.suppressedSources(1L, "team.retired", List.of(736L)))
                    .containsExactly(736L);
        } finally {
            logger.detachAppender(appender);
        }
        verifyNoInteractions(jdbc);
        assertThat(appender.list)
                .as("one event for each kind, not one for each call")
                .hasSize(2)
                .allSatisfy(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                    assertThat(event.getKeyValuePairs())
                            .extracting(pair -> pair.key)
                            .containsExactly("event.name", "item.kind");
                    assertThat(event.getFormattedMessage()).doesNotContain("731", "732", "733", "734", "735", "736");
                });
        assertThat(appender.list)
                .extracting(event -> event.getKeyValuePairs().get(1).value)
                .containsExactly("team.unowned", "team.retired");
        assertThat(appender.list)
                .extracting(event -> event.getKeyValuePairs().getFirst().value)
                .containsOnly("person_data.source_owner_missing");
    }

    @Test
    void shouldRejectDuplicateSourceAttributionOwnersBeforeProcessingCanStart() {
        var owner = mock(PersonSourceIdentityContributor.class);
        when(owner.itemKinds()).thenReturn(Set.of("scm.issue", "scm.pull_request", "chat.thread", "docs.document"));
        assertThatThrownBy(() -> new IdentityRestrictionService(
                        mock(JdbcTemplate.class),
                        List.of(owner, owner),
                        mock(PersonDataCopyFence.class),
                        (kind, refs) -> {}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exactly one");
    }
}
