package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class PullRequestContentSourceTest extends BaseUnitTest {

    @Test
    void shouldOnlyReadTheBoundedInlinePageWhenOpeningDiscussionEvidence() {
        var stored = mock(StoredWorkReader.class);
        var source = new PullRequestContentSource(new ObjectMapper(), stored);
        source.commentsForRead(456L, author -> false);
        verify(stored).lineComments(456L, 48);
    }
}
