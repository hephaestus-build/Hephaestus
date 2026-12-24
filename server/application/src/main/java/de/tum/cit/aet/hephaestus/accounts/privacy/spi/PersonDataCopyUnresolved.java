package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.io.Serial;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A copy outside Hephaestus whose provider write started and that nothing settled, so nothing says where its words are.
 * An erasure that meets one that can still settle ({@link #settles()}) is admitted and stops with its hold until an
 * administrator settles the copy. The request page lists the copy by {@link #copies()}, and the reason names the copy
 * and the check that settles it.
 */
public final class PersonDataCopyUnresolved extends ResponseStatusException {
    @Serial
    private static final long serialVersionUID = 1L;

    /** The store's copies outside Hephaestus. The locator of an unresolved copy names the copy and its check. */
    private final transient List<PersonDataContributor.ExternalDelivery> copies;

    private final transient List<PersonDataContributor.ExternalDelivery> withoutAnswer;

    private final boolean settles;

    private final transient Runnable checks;

    public PersonDataCopyUnresolved(String reason, List<PersonDataContributor.ExternalDelivery> copies) {
        this(reason, copies, List.of(), true, () -> {});
    }

    /**
     * @param withoutAnswer the {@code copies} that {@link #withoutAnswer()} gives
     * @param settles what {@link #settles()} gives
     * @param checks what {@link #startChecks()} runs
     */
    public PersonDataCopyUnresolved(
            String reason,
            List<PersonDataContributor.ExternalDelivery> copies,
            List<PersonDataContributor.ExternalDelivery> withoutAnswer,
            boolean settles,
            Runnable checks) {
        super(HttpStatus.CONFLICT, reason);
        this.copies = List.copyOf(copies);
        this.withoutAnswer = List.copyOf(withoutAnswer);
        this.settles = settles;
        this.checks = checks;
    }

    public List<PersonDataContributor.ExternalDelivery> copies() {
        return copies;
    }

    /**
     * Those of {@link #copies()} in an answer that a receipt settled and that was deleted since, for example by another
     * person's erasure. Nothing writes such a copy any more, and nothing can name its Slack reply again.
     */
    public List<PersonDataContributor.ExternalDelivery> withoutAnswer() {
        return withoutAnswer;
    }

    /** Whether an unresolved copy can still settle: one of {@link #copies()} that is not {@link #withoutAnswer()}. */
    public boolean settles() {
        return settles;
    }

    /**
     * Lets the store that refused check its copies at their provider, once the caller's transaction has ended. An
     * erasure that now waits calls it. A page that only lists the copies does not.
     */
    public void startChecks() {
        checks.run();
    }
}
