package de.tum.cit.aet.hephaestus.reviews.runs.context;

import static de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckTestFixtures.facts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckProofAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CitedSourceAccessTest extends BaseUnitTest {
    @Test
    void shouldRecheckExactWorkspaceResultsAndPurposeWithoutInventingAViewer() {
        var checks = mock(CheckProofAccess.class);
        var rows = List.of(
                ReviewCheck.builder().id(UUID.randomUUID()).workspaceId(1).build());
        var id = rows.getFirst().getId();
        var purpose = SourceUsePurpose.CONVERSATIONAL_MENTORING;
        var access = new CitedSourceAccess(checks);
        when(checks.permitsAll(1, facts(rows), purpose)).thenReturn(Set.of(id));
        assertThat(access.permitsAll(1, facts(rows), purpose)).containsExactly(id);
        when(checks.permitsAll(1, facts(rows), purpose)).thenReturn(Set.of());
        assertThat(access.permitsAll(1, facts(rows), purpose)).isEmpty();
        assertThat(access.permitsAll(9, facts(rows), purpose)).isEmpty();
        assertThat(access.permitsAll(1, facts(rows), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isEmpty();
    }
}
