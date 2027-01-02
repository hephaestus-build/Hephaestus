package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.slack.api.model.File;
import com.slack.api.model.Message;
import com.slack.api.model.Reaction;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class SlackMessageDetailsTest extends BaseUnitTest {
    private final Message message = new Message();
    private final Reaction reaction = new Reaction();
    private final File file = new File();

    SlackMessageDetailsTest() {
        message.setUser("U1");
        message.setText("caption");
        message.setChannel("C1");
        reaction.setName("eyes");
        reaction.setCount(7);
        reaction.setUsers(List.of("REACTOR"));
        message.setReactions(List.of(reaction));
        file.setId("F1");
        file.setUser("U1");
        file.setUserTeam("T1");
        file.setChannels(List.of("C1"));
        file.setFileAccess("visible");
        file.setMode("hosted");
        file.setName("review.pdf");
        file.setFiletype("pdf");
        file.setSize(195);
        file.setUrlPrivate("https://private.example");
        message.setFiles(List.of(file));
    }

    private SlackMessageDetails.Scopes scopes(String names) {
        return SlackMessageDetails.Scopes.reported(Map.of("x-oauth-scopes", List.of(names)));
    }

    @Test
    void shouldStoreAuthoritativeCountsAndSharedFileMetadata() {
        var facts = SlackMessageDetails.observed(message, "T1", "C1", scopes("files:read, reactions:read"));
        assertThat(facts)
                .isEqualTo(new SlackMessageDetails(
                        Map.of("eyes", 7), Map.of("F1", new SlackMessageDetails.File("pdf", 195, "review.pdf"))));
        assertThat(new ObjectMapper().writeValueAsString(facts)).doesNotContain("REACTOR", "https", "caption", "U1");
    }

    @Test
    void shouldKeepReadingOldFilesAndRejectPathsAndOversizedNames() {
        var old = new ObjectMapper().readValue("{\"type\":\"pdf\",\"bytes\":195}", SlackMessageDetails.File.class);
        assertThat(old.name()).isNull();
        for (String invalid : List.of("a/b", "a\\b", "x".repeat(256), "a\nb")) {
            file.setName(invalid);
            var observed = SlackMessageDetails.observed(message, "T1", "C1", scopes("files:read"));
            assertThat(observed).isEqualTo(new SlackMessageDetails(Map.of(), Map.of("F1", old)));
        }
    }

    @Test
    void shouldWithholdEachFactWithoutItsScopeOrShare() {
        assertThat(SlackMessageDetails.observed(message, "T1", "C1", SlackMessageDetails.Scopes.reported(null)))
                .isNull();
        assertThat(SlackMessageDetails.observed(message, "T1", "C1", scopes("reactions:read.extra, files:write")))
                .isNull();
        assertThat(SlackMessageDetails.observed(message, "T1", "C1", scopes("reactions:read")))
                .isEqualTo(new SlackMessageDetails(Map.of("eyes", 7), Map.of()));
        var files = scopes("files:read");
        assertThat(SlackMessageDetails.observed(message, "T2", "C1", files)).isNull();
        file.setChannels(List.of("C2"));
        assertThat(SlackMessageDetails.observed(message, "T1", "C1", files)).isNull();
        file.setChannels(List.of("C1"));
        file.setFileAccess("check_file_info");
        assertThat(SlackMessageDetails.observed(message, "T1", "C1", files)).isNull();
        file.setFileAccess("visible");
        message.setText("");
        assertThat(SlackMessageDetails.observed(message, "T1", "C1", files)).isNull();
    }

    @Test
    void shouldRefuseAmbiguousFileIdsEvenWhenOnlyOneCopyIsShared() {
        var hidden = new File();
        hidden.setId(file.getId());
        hidden.setFileAccess("check_file_info");
        for (var sources : List.of(List.of(file, hidden), List.of(hidden, file), List.of(file, file))) {
            message.setFiles(sources);
            assertThat(SlackMessageDetails.observed(message, "T1", "C1", scopes("files:read")))
                    .isNull();
        }
    }

    @Test
    void shouldRejectDuplicateTotalsAndOversizedLists() {
        var both = scopes("reactions:read,files:read");
        message.setReactions(List.of(reaction, reaction));
        assertThat(SlackMessageDetails.observed(message, "T1", "C1", both)).isNull();
        message.setReactions(Collections.nCopies(51, reaction));
        message.setFiles(Collections.nCopies(21, file));
        assertThat(SlackMessageDetails.observed(message, "T1", "C1", both)).isNull();
    }
}
