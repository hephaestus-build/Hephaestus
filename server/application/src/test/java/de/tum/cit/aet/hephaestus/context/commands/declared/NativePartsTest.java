package de.tum.cit.aet.hephaestus.context.commands.declared;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.declared.NativeParts.Part;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class NativePartsTest extends BaseUnitTest {
    @Test
    void shouldReadBackEachReferenceAndNameThePartsThatAreMissing() {
        var parts = new NativeParts(List.of(
                new Part("summary", "PRR_a=="), new Part("n0", "gid://gitlab/DiffNote/7"), new Part("n1", null)));

        assertThat(NativeParts.of(parts.nativeId())).contains(parts);
        assertThat(parts.missing()).containsExactly("n1");
        assertThat(parts.posted("n1")).isEmpty();
    }

    @Test
    void shouldLeaveTheNativeIdOfAnotherActionAlone() {
        assertThat(NativeParts.of("1000")).isEmpty();
        assertThat(NativeParts.of("MDEyOklzc3VlQ29tbWVudA==")).isEmpty();
        assertThat(NativeParts.of(null)).isEmpty();
    }

    @Test
    void shouldHaveNothingLeftOnlyAfterEveryPostedPartIsGone() {
        var summary = new Part("summary", "1");
        var note = new Part("n0", "2");
        var parts = new NativeParts(List.of(summary, note, new Part("n1", null)));

        assertThat(parts.without(List.of(note)).orElseThrow().posted()).containsExactly(summary);
        assertThat(parts.without(List.of(summary, note))).isEmpty();
    }
}
