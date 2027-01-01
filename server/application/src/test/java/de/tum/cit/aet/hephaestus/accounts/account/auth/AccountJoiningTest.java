package de.tum.cit.aet.hephaestus.accounts.account.auth;

import static de.tum.cit.aet.hephaestus.accounts.account.domain.Account.Status.ACTIVE;
import static de.tum.cit.aet.hephaestus.accounts.account.domain.Account.Status.BLOCKED;
import static de.tum.cit.aet.hephaestus.accounts.account.domain.Account.Status.DELETED;
import static de.tum.cit.aet.hephaestus.accounts.account.domain.Account.Status.DELETING;
import static de.tum.cit.aet.hephaestus.accounts.account.domain.Account.Status.UNCLAIMED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountJoining.Answers;
import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountJoining.Ownership;
import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountJoining.Recovery;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class AccountJoiningTest {
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void shouldApplyTheJoiningRule(String name, Object decision, Object expected) {
        assertThat(decision).as(name).isEqualTo(expected);
    }

    static Stream<Arguments> cases() {
        var key = PersonIdentity.of(1, "person", "team");
        var other = PersonIdentity.of(1, "person", "another");
        var early = Instant.EPOCH;
        var late = early.plusSeconds(1);
        var missing = new Answers(true, null, null, null, null);
        var target = new Answers(true, AiChoice.CLOUD, early, "2026-01-01", early);
        var newer = new Answers(true, AiChoice.NO_AI, late, "2026-02-01", null);
        var tied = new Answers(true, AiChoice.NO_AI, early, null, null);
        var paused = new Answers(false, null, null, null, null);
        return Stream.of(
                arguments("the source has no identity", AccountJoining.ownership(List.of(), key), Ownership.EMPTY),
                arguments(
                        "the subject belongs to another team",
                        AccountJoining.ownership(List.of(other), key),
                        Ownership.MISMATCH),
                arguments(
                        "one identity matches exactly",
                        AccountJoining.ownership(List.of(other, key), key),
                        Ownership.VERIFIED),
                arguments(
                        "an active account can take an unclaimed account",
                        AccountJoining.mayJoin(UNCLAIMED, ACTIVE),
                        true),
                arguments("the target can be blocked", AccountJoining.mayJoin(UNCLAIMED, BLOCKED), true),
                arguments("a blocked source cannot join", AccountJoining.mayJoin(BLOCKED, ACTIVE), false),
                arguments("the source is being erased", AccountJoining.mayJoin(DELETING, ACTIVE), false),
                arguments("the source was erased", AccountJoining.mayJoin(DELETED, ACTIVE), false),
                arguments("two active accounts cannot join", AccountJoining.mayJoin(ACTIVE, ACTIVE), false),
                arguments("two unclaimed accounts cannot join", AccountJoining.mayJoin(UNCLAIMED, UNCLAIMED), false),
                arguments("the target is being erased", AccountJoining.mayJoin(UNCLAIMED, DELETING), false),
                arguments("the target was erased", AccountJoining.mayJoin(UNCLAIMED, DELETED), false),
                arguments("neither account answered", AccountJoining.answers(missing, missing), missing),
                arguments("only the target answered", AccountJoining.answers(missing, target), target),
                arguments("only the source answered", AccountJoining.answers(newer, missing), newer),
                arguments(
                        "a later source answer replaces the choice and clears personal consent",
                        AccountJoining.answers(newer, target),
                        newer),
                arguments(
                        "equal times keep the target answer and consent", AccountJoining.answers(tied, target), target),
                arguments("the target answered later", AccountJoining.answers(tied, newer), newer),
                arguments(
                        "personal consent cannot transfer from the source",
                        AccountJoining.answers(target, missing),
                        new Answers(true, AiChoice.CLOUD, early, "2026-01-01", null)),
                arguments("the source paused delivery", AccountJoining.answers(paused, missing), paused),
                arguments("the target paused delivery", AccountJoining.answers(missing, paused), paused),
                arguments(
                        "recovery includes the named owner even after a later link",
                        AccountJoining.recovery(1, 1, early, late),
                        Recovery.INCLUDE),
                arguments(
                        "a later link to another owner is excluded",
                        AccountJoining.recovery(1, 2, early, late),
                        Recovery.EXCLUDE),
                arguments(
                        "an earlier link to another owner requires a claim check",
                        AccountJoining.recovery(1, 2, late, early),
                        Recovery.CHECK_UNCLAIMED),
                arguments(
                        "an equal link time requires a claim check",
                        AccountJoining.recovery(1, 2, early, early),
                        Recovery.CHECK_UNCLAIMED),
                arguments(
                        "an undated link requires a claim check",
                        AccountJoining.recovery(1, 2, null, late),
                        Recovery.CHECK_UNCLAIMED));
    }
}
