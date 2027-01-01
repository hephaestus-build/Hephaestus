package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static de.tum.cit.aet.hephaestus.context.evidence.ReadVersions.State.CHANGED;
import static de.tum.cit.aet.hephaestus.context.evidence.ReadVersions.State.SAME;
import static de.tum.cit.aet.hephaestus.context.evidence.ReadVersions.State.UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class ReadVersionsTest {
    private static ObjectNode answer(String state) {
        return EvidenceService.JSON.createObjectNode().put("state", state);
    }

    @Test
    void aDescriptionEditDoesNotChangeTheHeadButDoesChangeTheOpenedPart() {
        var before =
                answer("opened").put("item", "4").put("part", "description").put("version", "d1");
        assertThat(StoredReceipts.compare(before, before.deepCopy().put("version", "d2")))
                .isEqualTo(CHANGED);
        assertThat(StoredReceipts.compare(before, before.deepCopy().put("title", "New label")))
                .isEqualTo(SAME);
        assertThat(StoredReceipts.compare(before, answer("gap").put("reason", "refused")))
                .isEqualTo(UNAVAILABLE);
        assertThat(StoredReceipts.compare(before, answer("opened"))).isEqualTo(UNAVAILABLE);
    }

    @Test
    void aCompleteEmptyListCanChangeEvenWhenNoMemberWasOpened() {
        var empty = answer("candidates").put("completeAt", "head");
        empty.putArray("items");
        var added = empty.deepCopy();
        added.withArray("items")
                .addObject()
                .put("item", "4")
                .put("part", "discussion")
                .put("member", "1")
                .put("version", "v1");
        assertThat(StoredReceipts.compare(empty, added)).isEqualTo(CHANGED);
        assertThat(StoredReceipts.compare(added, empty)).isEqualTo(CHANGED);
        assertThat(StoredReceipts.compare(added, empty.deepCopy().put("gap", "unavailable")))
                .isEqualTo(UNAVAILABLE);
        assertThat(StoredReceipts.compare(empty, empty.deepCopy())).isEqualTo(SAME);
        assertThat(StoredReceipts.compare(empty, answer("fixed").put("version", "head")))
                .isEqualTo(SAME);
        assertThat(StoredReceipts.compare(empty, answer("fixed").put("version", "next")))
                .isEqualTo(CHANGED);
    }

    @Test
    void aLinkedItemAndItsRevisionBothMatterButItsDisplayLabelDoesNot() {
        var before = answer("candidates").put("completeAt", "head");
        before.putArray("items")
                .addObject()
                .put("item", "item:8:a")
                .put("part", "body")
                .put("version", "v1");
        var after = before.deepCopy();
        var linked = (ObjectNode) after.at("/items/0");
        linked.put("title", "New title");
        assertThat(StoredReceipts.compare(before, after)).isEqualTo(SAME);
        linked.put("version", "v2");
        assertThat(StoredReceipts.compare(before, after)).isEqualTo(CHANGED);
        linked.put("version", "v1").put("item", "item:8:b");
        assertThat(StoredReceipts.compare(before, after)).isEqualTo(CHANGED);
    }
}
