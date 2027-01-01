package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class ScmPersonSourceIdentityContributorTest extends BaseUnitTest {
    /** The erasure of a person looks for copies only under the kinds that are named here. */
    @Test
    void shouldNameTheChangesThatAPersonWroteUnderTheKindOfEachTool() {
        var work = mock(WorkPeople.class);
        when(work.changesWrittenBy(List.of(7L))).thenReturn(Set.of(5L));
        when(work.reviewsOf(Set.of(5L))).thenReturn(Set.of(6L));
        var contributor = new ScmPersonSourceIdentityContributor(
                mock(JdbcTemplate.class),
                mock(ScmItemQueryRepository.class),
                mock(RecordedConnections.class),
                work,
                mock(RepositoryMonitors.class));

        assertThat(contributor.sourcesWithChangeBy(new PersonScope(null, List.of(), List.of(7L))))
                .containsEntry(ItemKind.GITHUB_PULL_REQUEST, Set.of(5L))
                .containsEntry(ItemKind.GITLAB_MERGE_REQUEST, Set.of(5L))
                .containsEntry(ItemKind.GITHUB_PULL_REQUEST_REVIEW, Set.of(6L));
    }
}
