package de.tum.cit.aet.hephaestus.mentoring.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ConversationTurnPartialDTOTest extends BaseUnitTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shouldCarryTheStageTheHostNamed() {
        ConversationTurnPartialDTO partial = ConversationTurnPartialDTO.from(mapper.readTree("""
            {"activity":"tool","tool":"fetch_context","stage":"conversation.stage.practice","messages":[]}
            """));

        assertThat(partial.activity()).isEqualTo(ConversationTurnPartialDTO.Activity.TOOL);
        assertThat(partial.stage()).isEqualTo("Reading your practice feedback…");
        assertThat(partial.stageLabel()).isNotNull().satisfies(label -> {
            assertThat(label.code()).isEqualTo("conversation.stage.practice");
            assertThat(label.text()).isEqualTo("Reading your practice feedback…");
        });
    }

    @Test
    void shouldReadASnapshotWithoutAStageAsThinking() {
        ConversationTurnPartialDTO partial = ConversationTurnPartialDTO.from(mapper.readTree("""
            {"activity":"thinking","tool":null,"messages":[]}
            """));

        assertThat(partial.stage()).isEqualTo("Thinking…");
    }

    @Test
    void shouldShowTheGenericLabelForAStageThatIsNotACatalogCode() {
        for (String stage : new String[] {"conversation.stage.retired", "Reading the repository"}) {
            ConversationTurnPartialDTO partial = ConversationTurnPartialDTO.from(mapper.readTree("""
                {"activity":"thinking","stage":"%s","messages":[]}
                """.formatted(stage)));

            assertThat(partial.stageLabel()).isNotNull().satisfies(label -> {
                assertThat(label.code()).isEqualTo("conversation.stage.unknown");
                assertThat(label.text()).isEqualTo("Working…");
            });
        }
    }
}
