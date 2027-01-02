package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class PersonDataParityTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shouldDetectAMissingColumnAndAnotherSubjectInEitherFile() {
        for (String schema : List.of("1.0", "3.0")) {
            var file =
                    mapper.createObjectNode().put("schemaVersion", schema).put("generatedAt", "2026-01-01T00:00:00Z");
            file.putArray("records").addObject().put("subject", 8).putNull("cleared");
            var second = file.deepCopy().put("generatedAt", "2026-01-02T00:00:00Z");
            PersonDataParity.sameFile(file, second);
            var missing = second.deepCopy();
            ((ObjectNode) missing.withArray("records").get(0)).remove("cleared");
            assertThatThrownBy(() -> PersonDataParity.sameFile(file, missing)).isInstanceOf(AssertionError.class);
            ((ObjectNode) second.withArray("records").get(0)).put("subject", 9);
            assertThatThrownBy(() -> PersonDataParity.sameFile(file, second)).isInstanceOf(AssertionError.class);
        }
    }

    @Test
    void shouldDetectARetainedRowAndAChangedReceipt() {
        var expected = new PersonDataParity.Effects("{}", List.of(List.of()), List.of());
        var retained = new PersonDataParity.Effects("{}", List.of(List.of("row")), List.of());
        var changed = new PersonDataParity.Effects("{\"store\":1}", expected.affected(), expected.other());
        assertThatThrownBy(() -> expected.assertUnchanged(retained)).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> expected.assertUnchanged(changed)).isInstanceOf(AssertionError.class);
    }
}
