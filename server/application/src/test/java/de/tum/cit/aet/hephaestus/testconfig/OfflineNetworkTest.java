package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;

// The JDK caches failed lookups, so each test resolves a name that no other class resolves.
class OfflineNetworkTest extends BaseUnitTest {

    @Test
    void shouldResolveWithoutAnAttemptWhenTheNameIsTheLocalHostsCanonicalName() throws UnknownHostException {
        InetAddress local = InetAddress.getLocalHost();

        String canonical = local.getCanonicalHostName();

        assertThat(InetAddress.getAllByName(canonical)).contains(local);
        assertThat(OfflineNetwork.attempts()).isEmpty();
    }

    @Test
    void shouldRefuseAndRecordWhenTheHostIsReal() {
        assertThatThrownBy(() -> InetAddress.getAllByName("refused.offline-network-test.dev"))
                .isInstanceOf(UnknownHostException.class);

        assertThat(OfflineNetwork.attempts()).containsExactly("refused.offline-network-test.dev");
        assertThat(OfflineNetwork.forgetAttempts(CurrentTest.id())).containsExactly("refused.offline-network-test.dev");
    }

    @Test
    void shouldFailWithoutAnAttemptWhenTheNameIsReserved() {
        assertThatThrownBy(() -> InetAddress.getAllByName("reserved.offline-network-test.example"))
                .isInstanceOf(UnknownHostException.class);

        assertThat(OfflineNetwork.attempts()).isEmpty();
    }

    @Test
    void shouldResolveToTheDeclaredAddressWhenATestDeclaredTheName() throws UnknownHostException {
        OfflineNetwork.answer("declared.offline-network-test.dev", OfflineNetwork.PUBLIC_ADDRESS);

        InetAddress[] declared = InetAddress.getAllByName("declared.offline-network-test.dev");

        assertThat(declared).extracting(InetAddress::getHostAddress).containsExactly(OfflineNetwork.PUBLIC_ADDRESS);
        assertThat(OfflineNetwork.attempts()).isEmpty();
    }
}
