package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class CommentErasureTest extends BaseUnitTest {
    @Test
    void namesACommentByItsWorkspaceItsItemItsPlaceAndItsNumber() {
        assertThat(CommentErasure.key(1, 8, 5))
                .isEqualTo(CommentErasure.key(1, 8, 5))
                .isNotIn(
                        CommentErasure.key(3, 8, 5),
                        CommentErasure.key(1, 9, 5),
                        CommentErasure.key(1, 8, 6),
                        CommentErasure.generalKey(1, 8, 5));
    }
}
