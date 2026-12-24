package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch.SearchScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** The search takes its branch as text, so the description lists the values by hand. */
class SearchBranchDescriptionTest extends BaseUnitTest {

    @Test
    void shouldDescribeEachBranchThatTheSearchTakes() throws NoSuchMethodException {
        var branch = ConversationTurnController.SearchRequest.class.getMethod("branch");

        assertThat(branch.getAnnotation(Schema.class).allowableValues())
                .containsExactlyInAnyOrder(Arrays.stream(SearchScope.values())
                        .map(scope -> scope.name().toLowerCase(Locale.ROOT))
                        .toArray(String[]::new));
    }
}
