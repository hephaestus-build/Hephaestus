package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class ScmVersionTest extends BaseUnitTest {
    @Test
    void shouldChangeVersionWhenBaseChangesAtTheSameHead() {
        var first = ScmVersion.pullRequest("a".repeat(40), "b".repeat(40), "Title", null);
        var second = ScmVersion.pullRequest("c".repeat(40), "b".repeat(40), "Title", null);
        assertThat(first.value()).isNotEqualTo(second.value());
        assertThat(ScmVersion.reviewedHead(first)).isEqualTo("b".repeat(40));
        assertThat(first.provider().value()).isEqualTo("b".repeat(40));
        assertThat(second.provider().value()).isEqualTo("b".repeat(40));
        assertThatThrownBy(() -> new ItemVersion(first.value() + "x", first.baseVersion()).provider())
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldDistinguishUnknownBodyAndEmptyBody() {
        assertThat(ScmVersion.ofContentDigest("Title", null)).isNotEqualTo(ScmVersion.ofContentDigest("Title", ""));
    }

    @Test
    void shouldRefuseAReviewVersionWhoseRecordedBaseContradictsItsRange() {
        var version = ScmVersion.pullRequest("a".repeat(40), "b".repeat(40), "Title", null);
        var contradictory = new ItemVersion(version.value(), "c".repeat(40));
        assertThat(ScmVersion.parse(contradictory)).isEmpty();
        assertThatThrownBy(() -> ScmVersion.reviewedHead(contradictory)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(contradictory::provider).isInstanceOf(SecurityException.class);
        assertThat(new ItemVersion(version.value(), null).provider().value())
                .as("the event ledger stores the value without the base")
                .isEqualTo("b".repeat(40));
    }
}
