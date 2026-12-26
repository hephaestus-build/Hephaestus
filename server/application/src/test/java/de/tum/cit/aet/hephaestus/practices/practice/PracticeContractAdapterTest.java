package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class PracticeContractAdapterTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;

    @Mock
    private PracticeRepository practices;

    @Mock
    private PracticeVersionRepository versions;

    @Mock
    private PracticeGroupRepository groups;

    @Mock
    private PracticeVersionService service;

    @Mock
    private ReviewPracticeFilterRepository filters;

    @InjectMocks
    private PracticeContractAdapter contract;

    @Test
    void shouldReadNothingWhenNoIdIsAsked() {
        assertThat(contract.slugs(WORKSPACE, Set.of())).isEmpty();
        assertThat(contract.scannedKinds(WORKSPACE, Set.of())).isEmpty();
        assertThat(contract.matching(WORKSPACE, null, null)).isEmpty();
        verifyNoInteractions(practices, versions, groups, service, filters);
    }
}
