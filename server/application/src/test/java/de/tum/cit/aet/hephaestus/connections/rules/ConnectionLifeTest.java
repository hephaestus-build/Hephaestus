package de.tum.cit.aet.hephaestus.connections.rules;

import static de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.Notice.DATA_WAITS;
import static de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.Notice.ENDED;
import static de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.Notice.REMOVAL_AT_PROVIDER_DUE;
import static de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.Notice.REMOVED_AT_PROVIDER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.ChangedSinceRead;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.Connect;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.End;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.Ending;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.Facts;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.KeptData;
import de.tum.cit.aet.hephaestus.connections.rules.ConnectionLife.KeptDataAnswer;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class ConnectionLifeTest {
    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");
    private static final Instant BEFORE = NOW.minusNanos(1);
    private static final Instant AFTER = NOW.plusNanos(1);
    private static final Instant DATE = Instant.parse("2026-11-10T12:00:00Z");

    private static final long SEEN = 4;
    private static final long OLDER = 3;
    private static final long NEWER = 5;

    private static final Facts NEW = new Facts(false, true, SEEN, null);

    private static Facts active(long generation) {
        return new Facts(true, false, generation, null);
    }

    private static Facts ended(long generation, @Nullable Instant eraseAfter) {
        return new Facts(false, false, generation, eraseAfter);
    }

    static Stream<Arguments> connects() {
        return Stream.of(
                arguments("new", NEW, false, new Connect.Start(false, false)),
                arguments("new, checked", NEW, true, new Connect.Start(false, false)),
                arguments("ended, no data", ended(SEEN, null), true, new Connect.Start(true, false)),
                arguments("ended, data waits", ended(SEEN, DATE), true, new Connect.Start(true, true)),
                arguments("ended, no check", ended(SEEN, null), false, new Connect.NeedsCheck()),
                arguments("ended, data waits, no check", ended(SEEN, DATE), false, new Connect.NeedsCheck()),
                arguments("ended later", ended(NEWER, null), true, new ChangedSinceRead()),
                arguments("ended later, no check", ended(NEWER, null), false, new ChangedSinceRead()),
                arguments("ended earlier", ended(OLDER, null), true, new ChangedSinceRead()),
                arguments("new, changed", new Facts(false, true, NEWER, null), true, new ChangedSinceRead()),
                arguments("active", active(SEEN), true, new Connect.AlreadyActive()),
                arguments("active, no check", active(SEEN), false, new Connect.AlreadyActive()),
                arguments("active in a later life", active(NEWER), true, new Connect.AlreadyActive()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("connects")
    void shouldDecideWhatARequestToConnectDoes(String name, Facts stored, boolean checked, Connect expected) {
        assertThat(ConnectionLife.connect(stored, SEEN, checked)).isEqualTo(expected);
    }

    static Stream<Arguments> endings() {
        return Stream.of(
                arguments(
                        new Ending.Disconnected(NOW),
                        new End.Finish(true, true, NOW, List.of(DATA_WAITS, REMOVAL_AT_PROVIDER_DUE, ENDED))),
                arguments(
                        new Ending.DisconnectedBeforeRestore(DATE),
                        new End.Finish(true, true, DATE, List.of(DATA_WAITS, REMOVAL_AT_PROVIDER_DUE, ENDED))),
                arguments(
                        new Ending.CredentialRefused(DATE),
                        new End.Finish(false, false, DATE, List.of(DATA_WAITS, ENDED))),
                arguments(
                        new Ending.RemovedAtProvider(),
                        new End.Finish(true, false, null, List.of(REMOVED_AT_PROVIDER, ENDED))),
                arguments(new Ending.Erased(), new End.Finish(true, false, null, List.of(ENDED))),
                arguments(new Ending.ReaderDisconnected(), new End.Finish(false, false, null, List.of(ENDED))),
                arguments(new Ending.Replaced(), new End.Finish(false, false, null, List.of(ENDED))));
    }

    @Test
    void shouldListEachEnding() {
        Stream<Class<?>> listed =
                endings().map(line -> Objects.requireNonNull(line.get()[0]).getClass());
        assertThat(listed).containsExactlyInAnyOrder(Ending.class.getPermittedSubclasses());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endings")
    void shouldFinishAnActiveConnectionOnlyInTheLifeThatTheCallerRead(Ending ending, End expected) {
        assertThat(ConnectionLife.end(active(SEEN), SEEN, ending)).isEqualTo(expected);
        assertThat(ConnectionLife.end(active(NEWER), SEEN, ending)).isEqualTo(new ChangedSinceRead());
        assertThat(ConnectionLife.end(active(OLDER), SEEN, ending)).isEqualTo(new ChangedSinceRead());
    }

    /** An ended connection answers the same to a caller that read an earlier life. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("endings")
    void shouldLeaveAnEndedConnectionEnded(Ending ending, End ignored) {
        var confirmed = new End.AlreadyEnded(null, true);
        var waits = new End.AlreadyEnded(null, false);
        var dueNow = new End.AlreadyEnded(NOW, false);
        for (long generation : new long[] {SEEN, NEWER}) {
            assertThat(ConnectionLife.end(ended(generation, null), SEEN, ending))
                    .isEqualTo(confirmed);
            assertThat(ConnectionLife.end(ended(generation, BEFORE), SEEN, ending))
                    .isEqualTo(waits);
            assertThat(ConnectionLife.end(ended(generation, NOW), SEEN, ending)).isEqualTo(waits);
            assertThat(ConnectionLife.end(ended(generation, AFTER), SEEN, ending))
                    .isEqualTo(ending instanceof Ending.Disconnected ? dueNow : waits);
        }
    }

    @Test
    void shouldDisconnectAToolThatIsTurnedOffOnlyIfItLeavesNothingAtTheProvider() {
        assertThat(ConnectionLife.disconnect(true, true, NOW)).contains(new Ending.Disconnected(NOW));
        assertThat(ConnectionLife.disconnect(true, false, NOW)).contains(new Ending.Disconnected(NOW));
        assertThat(ConnectionLife.disconnect(false, false, NOW)).contains(new Ending.ReaderDisconnected());
        assertThat(ConnectionLife.disconnect(false, true, NOW)).isEqualTo(Optional.empty());
    }

    static Stream<Arguments> keptData() {
        var github = IntegrationKind.GITHUB;
        var gitlab = IntegrationKind.GITLAB;
        var slack = IntegrationKind.SLACK;
        return Stream.of(
                arguments("nothing kept", List.of(), KeptDataAnswer.FREE),
                arguments("same account, later", List.of(new KeptData(github, "1", AFTER)), KeptDataAnswer.FREE),
                arguments("same account, now", List.of(new KeptData(github, "1", NOW)), KeptDataAnswer.ERASING),
                arguments("same account, past", List.of(new KeptData(github, "1", BEFORE)), KeptDataAnswer.ERASING),
                arguments(
                        "other account, later",
                        List.of(new KeptData(github, "2", AFTER)),
                        KeptDataAnswer.OTHER_ACCOUNT),
                arguments("other account, now", List.of(new KeptData(github, "2", NOW)), KeptDataAnswer.ERASING),
                arguments(
                        "no account, later", List.of(new KeptData(github, null, AFTER)), KeptDataAnswer.OTHER_ACCOUNT),
                arguments(
                        "other kind of the family, later",
                        List.of(new KeptData(gitlab, "1", AFTER)),
                        KeptDataAnswer.OTHER_ACCOUNT),
                arguments(
                        "other kind of the family, now",
                        List.of(new KeptData(gitlab, "1", NOW)),
                        KeptDataAnswer.ERASING),
                arguments("other family, later", List.of(new KeptData(slack, "1", AFTER)), KeptDataAnswer.FREE),
                arguments("other family, past", List.of(new KeptData(slack, "1", BEFORE)), KeptDataAnswer.FREE),
                arguments(
                        "the first that stops it answers",
                        List.of(
                                new KeptData(slack, "1", BEFORE),
                                new KeptData(github, "1", AFTER),
                                new KeptData(gitlab, "1", AFTER),
                                new KeptData(github, "1", BEFORE)),
                        KeptDataAnswer.OTHER_ACCOUNT));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("keptData")
    void shouldLetOnlyTheSameAccountStartBesideKeptDataOfItsFamily(
            String name, List<KeptData> kept, KeptDataAnswer expected) {
        assertThat(ConnectionLife.besideKeptData(kept, IntegrationKind.GITHUB, "1", NOW))
                .isEqualTo(expected);
    }

    /** A GitHub token names no account. */
    @Test
    void shouldTakeTwoConnectionsWithoutAnAccountForTheSame() {
        var kept = List.of(new KeptData(IntegrationKind.GITHUB, null, AFTER));

        assertThat(ConnectionLife.besideKeptData(kept, IntegrationKind.GITHUB, null, NOW))
                .isEqualTo(KeptDataAnswer.FREE);
    }

    @Test
    void shouldKeepTheRestoredCredentialOnlyForARemovalThatTheEndOwes() {
        assertThat(ConnectionLife.endAgain(DATE, true)).isEqualTo(new Ending.DisconnectedBeforeRestore(DATE));
        assertThat(ConnectionLife.endAgain(DATE, false)).isEqualTo(new Ending.CredentialRefused(DATE));
    }

    @Test
    void shouldGiveRestoredDataTheDateOfItsEndButKeepItOnlyLonger() {
        assertThat(ConnectionLife.takesDateOfItsEnd(ended(SEEN, null), NOW)).isFalse();
        assertThat(ConnectionLife.takesDateOfItsEnd(ended(SEEN, BEFORE), NOW)).isTrue();
        assertThat(ConnectionLife.takesDateOfItsEnd(ended(SEEN, NOW), NOW)).isFalse();
        assertThat(ConnectionLife.takesDateOfItsEnd(ended(SEEN, AFTER), NOW)).isTrue();

        assertThat(ConnectionLife.staysLonger(ended(SEEN, null), NOW)).isFalse();
        assertThat(ConnectionLife.staysLonger(ended(SEEN, BEFORE), NOW)).isTrue();
        assertThat(ConnectionLife.staysLonger(ended(SEEN, NOW), NOW)).isFalse();
        assertThat(ConnectionLife.staysLonger(ended(SEEN, AFTER), NOW)).isFalse();
    }

    @Test
    void shouldEraseFromTheDateOn() {
        assertThat(ConnectionLife.isDue(null, NOW)).isFalse();
        assertThat(ConnectionLife.isDue(BEFORE, NOW)).isTrue();
        assertThat(ConnectionLife.isDue(NOW, NOW)).isTrue();
        assertThat(ConnectionLife.isDue(AFTER, NOW)).isFalse();
    }

    @Test
    void shouldSeeThatAnErasureTakesTheDataOfAnActiveConnectionOfTheFamily() {
        var github = IntegrationKind.GITHUB;
        assertThat(ConnectionLife.takesDataOfActive(github, List.of())).isFalse();
        assertThat(ConnectionLife.takesDataOfActive(github, List.of(IntegrationKind.SLACK)))
                .isFalse();
        assertThat(ConnectionLife.takesDataOfActive(github, List.of(IntegrationKind.SLACK, IntegrationKind.GITLAB)))
                .isTrue();
        assertThat(ConnectionLife.takesDataOfActive(github, List.of(github))).isTrue();
    }
}
