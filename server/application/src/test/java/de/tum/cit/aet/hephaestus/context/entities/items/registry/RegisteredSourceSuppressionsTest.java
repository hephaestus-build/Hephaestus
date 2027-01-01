package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;

class RegisteredSourceSuppressionsTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final String KIND = "slack.thread";
    private static final PersonIdentity RESTRICTED = new PersonIdentity(31L, "restricted", "team-a");
    private static final PersonIdentity FREE = new PersonIdentity(31L, "free", "team-a");

    @Mock
    private SourcePeople.Indexed holder;

    @Mock
    private Removals people;

    private SourceSuppressions suppressions;

    @BeforeEach
    void setUp() {
        when(holder.itemKinds()).thenReturn(Set.of(KIND));
        suppressions = new RegisteredSourceSuppressions(List.of(holder), people);
    }

    @Test
    void shouldCheckTheSelectedSourceAndWithholdUnresolvedItems() {
        var kind = new ItemKind(KIND);
        var item = new ItemRef(WORKSPACE, 42, kind, 23L);
        var sibling = new ItemRef(WORKSPACE, 42, kind, 24L);
        var missing = new ItemRef(WORKSPACE, 43, kind, 23L);
        when(holder.selectedSources(WORKSPACE, List.of(item))).thenReturn(Map.of(item, 9L));
        when(holder.sourcesOfErasedAuthors(WORKSPACE, KIND, List.of(9L))).thenReturn(Set.of(9L));
        assertThat(suppressions.cause(item)).isEqualTo(SourceSuppression.PERSON_RESTRICTED);
        assertThat(suppressions.cause(sibling)).isEqualTo(SourceSuppression.ATTRIBUTION_UNKNOWN);
        var batch = List.of(item, missing);
        when(holder.selectedSources(WORKSPACE, batch)).thenReturn(Map.of(item, 9L));
        when(holder.sourcesOfErasedAuthors(WORKSPACE, KIND, Set.of(9L))).thenReturn(Set.of(9L));
        assertThat(suppressions.suppressedItems(WORKSPACE, kind, batch)).containsExactlyInAnyOrder(42L, 43L);
    }

    @Test
    void shouldAskOnlyTheHolderOfTheVerifiedDocumentOrigin() {
        var outline = mock(SourcePeople.Documents.class);
        var other = mock(SourcePeople.Documents.class);
        var kind = DocumentEvents.DOCUMENT;
        when(outline.itemKinds()).thenReturn(Set.of(kind.value()));
        var alternate = new ItemKind("quillroom.document");
        when(other.itemKinds()).thenReturn(Set.of(alternate.value()));
        when(outline.tool()).thenReturn("OUTLINE");
        when(other.tool()).thenReturn("QUILLROOM");
        var first = new ItemRef(WORKSPACE, 41L, kind, 21L);
        var second = new ItemRef(WORKSPACE, 42L, alternate, 22L);
        when(outline.documentId(first)).thenReturn(Optional.of(101L));
        when(other.documentId(second)).thenReturn(Optional.of(102L));
        when(outline.sourcesOfErasedAuthors(WORKSPACE, kind.value(), List.of(101L)))
                .thenReturn(Set.of(101L));
        var checked = new RegisteredSourceSuppressions(List.of(outline, other), people);
        assertThat(checked.cause(first)).isEqualTo(SourceSuppression.PERSON_RESTRICTED);
        assertThat(checked.cause(second)).isEqualTo(SourceSuppression.NONE);
        assertThat(checked.cause(new ItemRef(WORKSPACE, 43L, kind, null)))
                .isEqualTo(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(checked.cause(new ItemRef(WORKSPACE, 44L, kind, 23L)))
                .isEqualTo(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(new RegisteredSourceSuppressions(List.of(outline), people).cause(second))
                .isEqualTo(SourceSuppression.ATTRIBUTION_UNKNOWN);
    }

    /**
     * Nobody can tell whom a source of an unowned kind names, so all of its sources are withheld. The log names the kind
     * and no source, once for each kind however often a read asks, and the read neither throws nor asks about a person.
     */
    @Test
    void shouldSuppressEverySourceAndLogOnlyTheKindWhenNoHolderAttributesTheKind() {
        var appender = new ListAppender<ILoggingEvent>();
        var logger = (Logger) LoggerFactory.getLogger(RegisteredSourceSuppressions.class);
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(suppressions.suppressed(WORKSPACE, "team.unowned", List.of(731L, 732L)))
                    .containsExactlyInAnyOrder(731L, 732L);
            assertThat(suppressions.isSuppressed(WORKSPACE, "team.unowned", 733L))
                    .isTrue();
            assertThat(suppressions.cause(WORKSPACE, "team.unowned", 734L))
                    .as("the cause names no person: nothing was erased")
                    .isEqualTo(SourceSuppression.ATTRIBUTION_UNKNOWN);
            assertThat(suppressions.isSuppressed(WORKSPACE, "team.retired", 735L))
                    .isTrue();
            assertThat(suppressions.suppressed(WORKSPACE, "team.retired", List.of(736L)))
                    .containsExactly(736L);
        } finally {
            logger.detachAppender(appender);
        }
        verifyNoInteractions(people);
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
    void shouldRejectDuplicateHoldersOfAKindBeforeProcessingCanStart() {
        assertThatThrownBy(() -> new RegisteredSourceSuppressions(List.of(holder, holder), people))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exactly one");
    }

    /** An erasure took the author off the source, so its attribution names that person no more. */
    @Test
    void shouldSuppressASourceWhoseAuthorAnErasureTookOff() {
        when(holder.sourcesOfErasedAuthors(WORKSPACE, KIND, List.of(1L, 2L))).thenReturn(Set.of(1L));
        when(holder.identitiesForSources(WORKSPACE, KIND, List.of(2L))).thenReturn(Map.of(2L, List.of(FREE)));

        assertThat(suppressions.suppressed(WORKSPACE, KIND, List.of(1L, 2L))).containsExactly(1L);
    }

    /** A person can be held by their account alone, without any provider identity. */
    @Test
    void shouldSuppressASourceThatNamesARestrictedAccountAndCheckAllAccountsInOneRead() {
        when(holder.accountsForSources(WORKSPACE, KIND, List.of(1L, 2L)))
                .thenReturn(Map.of(1L, Set.of(11L, 12L), 2L, Set.of(13L)));
        when(people.removedAccounts(Set.of(11L, 12L, 13L))).thenReturn(Set.of(12L));

        assertThat(suppressions.suppressed(WORKSPACE, KIND, List.of(1L, 2L))).containsExactly(1L);
        verify(people, times(1)).removedAccounts(anyCollection());
    }

    @Test
    void shouldSuppressEverySourceThatNamesARestrictedPersonAndCheckEachPersonOnce() {
        when(holder.identitiesForSources(WORKSPACE, KIND, List.of(1L, 2L, 3L)))
                .thenReturn(Map.of(1L, List.of(FREE, RESTRICTED), 2L, List.of(RESTRICTED), 3L, List.of(FREE)));
        when(people.isRemoved(FREE.serverId(), FREE.subject(), FREE.teamId())).thenReturn(false);
        when(people.isRemoved(31L, "restricted", "team-a")).thenReturn(true);

        assertThat(suppressions.suppressed(WORKSPACE, KIND, List.of(1L, 2L, 3L)))
                .containsExactlyInAnyOrder(1L, 2L);
        verify(people, times(1)).isRemoved(31L, "restricted", "team-a");
        verify(holder, never()).identitiesForSource(anyLong(), anyString(), anyLong());
    }

    @Test
    void shouldGiveARestrictionAsTheCauseAndNoneForASourceThatNamesNobodyRestricted() {
        when(holder.identitiesForSources(WORKSPACE, KIND, List.of(1L))).thenReturn(Map.of(1L, List.of(RESTRICTED)));
        when(holder.identitiesForSources(WORKSPACE, KIND, List.of(2L))).thenReturn(Map.of(2L, List.of(FREE)));
        when(people.isRemoved(31L, "restricted", "team-a")).thenReturn(true);

        assertThat(suppressions.cause(WORKSPACE, KIND, 1L)).isEqualTo(SourceSuppression.PERSON_RESTRICTED);
        assertThat(suppressions.cause(WORKSPACE, KIND, 2L)).isEqualTo(SourceSuppression.NONE);
    }
}
