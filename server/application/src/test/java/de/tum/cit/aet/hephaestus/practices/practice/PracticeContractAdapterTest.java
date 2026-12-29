package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import tools.jackson.databind.json.JsonMapper;

class PracticeContractAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;

    @Mock
    private PracticeRepository practices;

    @Mock
    private PracticeVersionRepository versions;

    @Mock
    private PracticeGroupRepository groups;

    @Mock
    private ReviewPracticeFilterRepository filters;

    @Mock
    private JsonMapper json;

    @InjectMocks
    private PracticeContractAdapter contract;

    @Test
    void shouldReadNothingWhenNoIdIsAsked() {
        assertThat(contract.practices(WORKSPACE, Set.of())).isEmpty();
        assertThat(contract.versions(WORKSPACE, Set.of())).isEmpty();
        assertThat(contract.declaredSources(WORKSPACE, Set.of())).isEmpty();
        assertThat(contract.bySlug(WORKSPACE, null, null)).isEmpty();
        verifyNoInteractions(practices, versions, groups, filters, json);
    }
}
