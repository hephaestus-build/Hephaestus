package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.context.ApplicationContext;

/** The owners that a proxy test names; a mock answers for every port and source that it leaves out. */
final class CallOwnerFixtures {
    private CallOwnerFixtures() {}

    static AttemptCallOwners owners(CallOwner... given) {
        return owners(List.of(given));
    }

    /** The owners of the server's context, with the given ones in their place. */
    static AttemptCallOwners owners(ApplicationContext context, CallOwner... given) {
        return owners(Stream.concat(Stream.of(given), context.getBeansOfType(CallOwner.class).values().stream())
                .toList());
    }

    private static AttemptCallOwners owners(List<CallOwner> given) {
        return new AttemptCallOwners(
                complete(GatewayAttempts.class, given, CallSource.REVIEW, CallSource.TURN),
                complete(AttemptCallScope.class, given, CallSource.values()),
                complete(AttemptCallBilling.class, given, CallSource.values()),
                complete(AttemptCallFence.class, given, CallSource.TURN, CallSource.MENTOR),
                complete(AttemptCallLimits.class, given, CallSource.REVIEW, CallSource.MENTOR));
    }

    /** The first given owner of each source. */
    private static <T extends CallOwner> List<T> complete(Class<T> port, List<CallOwner> given, CallSource... sources) {
        List<T> owners = new ArrayList<>();
        for (CallSource source : sources)
            owners.add(given.stream()
                    .filter(port::isInstance)
                    .map(port::cast)
                    .filter(owner -> owner.source() == source)
                    .findFirst()
                    .orElseGet(() -> {
                        T owner = mock(port);
                        lenient().when(owner.source()).thenReturn(source);
                        return owner;
                    }));
        return owners;
    }
}
