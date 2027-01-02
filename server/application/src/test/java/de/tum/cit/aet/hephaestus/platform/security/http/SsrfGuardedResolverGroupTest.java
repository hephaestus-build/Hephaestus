package de.tum.cit.aet.hephaestus.platform.security.http;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.security.PrivateHostAllowlist;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.netty.resolver.AddressResolver;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.ImmediateEventExecutor;
import io.netty.util.concurrent.Promise;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Proves the resolver wrapper rejects an answer that resolves to a non-public address (the DNS-rebind
 * close), and passes a public one through. A stub delegate returns a fixed resolution, so the test
 * exercises the gate logic without real DNS; {@link ImmediateEventExecutor} runs listeners inline.
 */
class SsrfGuardedResolverGroupTest extends BaseUnitTest {

    private static final EventExecutor EXEC = ImmediateEventExecutor.INSTANCE;
    private static final SocketAddress UNRESOLVED = InetSocketAddress.createUnresolved("host.test", 443);

    private static SsrfGuardedResolverGroup.GuardedResolver resolverReturning(String literalIp) throws Exception {
        InetSocketAddress fixed = new InetSocketAddress(InetAddress.getByName(literalIp), 443);
        return new SsrfGuardedResolverGroup.GuardedResolver(EXEC, new StubResolver(fixed));
    }

    @Test
    void resolveFailsWhenHostResolvesToInternalAddress() throws Exception {
        Future<InetSocketAddress> result = resolverReturning("169.254.169.254").resolve(UNRESOLVED);
        assertThat(result.isSuccess()).isFalse();
        assertThat(result.cause()).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void resolveAllFailsWhenAnyAddressIsInternal() throws Exception {
        Future<List<InetSocketAddress>> result = resolverReturning("10.0.0.9").resolveAll(UNRESOLVED);
        assertThat(result.isSuccess()).isFalse();
        assertThat(result.cause()).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void resolvePassesThroughPublicAddress() throws Exception {
        Future<InetSocketAddress> result = resolverReturning("8.8.8.8").resolve(UNRESOLVED);
        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getNow().getAddress().getHostAddress()).isEqualTo("8.8.8.8");
    }

    @Test
    void resolveIntoCallerPromiseGatesInternalAddress() throws Exception {
        // The 2-arg contract: the caller reads the promise it passed, NOT the returned future. The gate
        // MUST complete that promise with the validated verdict (a regression here is a silent bypass).
        Promise<InetSocketAddress> caller = EXEC.newPromise();
        Future<InetSocketAddress> ret = resolverReturning("169.254.169.254").resolve(UNRESOLVED, caller);

        assertThat(ret).isSameAs(caller);
        assertThat(caller.isSuccess()).isFalse();
        assertThat(caller.cause()).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void resolveIntoCallerPromisePassesPublicAddress() throws Exception {
        Promise<InetSocketAddress> caller = EXEC.newPromise();
        assertThat(resolverReturning("1.1.1.1").resolve(UNRESOLVED, caller)).isSameAs(caller);

        assertThat(caller.isSuccess()).isTrue();
        assertThat(caller.getNow().getAddress().getHostAddress()).isEqualTo("1.1.1.1");
    }

    @Test
    void resolveAllIntoCallerPromiseGatesInternalAddress() throws Exception {
        Promise<List<InetSocketAddress>> caller = EXEC.newPromise();
        assertThat(resolverReturning("10.0.0.9").resolveAll(UNRESOLVED, caller)).isSameAs(caller);

        assertThat(caller.isSuccess()).isFalse();
        assertThat(caller.cause()).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void blockedReasonRejectsUnresolvedAndInternal() throws Exception {
        assertThat(SsrfGuardedResolverGroup.blockedReason(InetSocketAddress.createUnresolved("x", 1)))
                .isInstanceOf(UnknownHostException.class)
                .hasNoCause();
        assertThat(SsrfGuardedResolverGroup.blockedReason(new InetSocketAddress(InetAddress.getLoopbackAddress(), 1)))
                .isInstanceOf(UnknownHostException.class)
                .hasCauseInstanceOf(BlockedAddressException.class);
        assertThat(SsrfGuardedResolverGroup.blockedReason(new InetSocketAddress(InetAddress.getByName("1.1.1.1"), 1)))
                .isNull();
    }

    /**
     * Used by the LLM proxy/probe when {@code hephaestus.llm.egress.allow-loopback=true}: a rebind to a
     * non-loopback private address must not be laundered through the exemption.
     */
    @Nested
    class LoopbackExemption {

        @Test
        void allowsLoopbackWhenExemptionEnabled() throws Exception {
            InetSocketAddress loopback = new InetSocketAddress(InetAddress.getLoopbackAddress(), 1);
            assertThat(SsrfGuardedResolverGroup.blockedReason("host.test", loopback, true, PrivateHostAllowlist.NONE))
                    .isNull();
        }

        @Test
        void stillBlocksNonLoopbackPrivateAddressesWhenExemptionEnabled() throws Exception {
            InetSocketAddress rfc1918 = new InetSocketAddress(InetAddress.getByName("10.0.0.9"), 1);
            assertThat(SsrfGuardedResolverGroup.blockedReason("host.test", rfc1918, true, PrivateHostAllowlist.NONE))
                    .isNotNull();
        }

        @Test
        void resolverPassesLoopbackThroughWhenGuardedResolverIsExempt() throws Exception {
            InetSocketAddress fixed = new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 443);
            SsrfGuardedResolverGroup.GuardedResolver resolver = new SsrfGuardedResolverGroup.GuardedResolver(
                    EXEC, new StubResolver(fixed), true, PrivateHostAllowlist.NONE);

            Future<InetSocketAddress> result = resolver.resolve(UNRESOLVED);

            assertThat(result.isSuccess()).isTrue();
            assertThat(result.getNow().getAddress().getHostAddress()).isEqualTo("127.0.0.1");
        }

        @Test
        void resolverStillBlocksLoopbackWhenNotExempt() throws Exception {
            InetSocketAddress fixed = new InetSocketAddress(InetAddress.getLoopbackAddress(), 443);
            SsrfGuardedResolverGroup.GuardedResolver resolver = new SsrfGuardedResolverGroup.GuardedResolver(
                    EXEC, new StubResolver(fixed), false, PrivateHostAllowlist.NONE);

            Future<InetSocketAddress> result = resolver.resolve(UNRESOLVED);

            assertThat(result.isSuccess()).isFalse();
            assertThat(result.cause()).isInstanceOf(UnknownHostException.class);
        }
    }

    /** {@code hephaestus.llm.egress.private-hosts}: the connect-time half of the operator's allow-list. */
    @Nested
    class PrivateHosts {

        private final PrivateHostAllowlist allowlist =
                PrivateHostAllowlist.parse(List.of("vllm.lab.test", "10.20.0.0/16"), List.of());

        private Future<InetSocketAddress> resolve(String host, String literalIp) throws Exception {
            InetSocketAddress fixed = new InetSocketAddress(InetAddress.getByName(literalIp), 443);
            return new SsrfGuardedResolverGroup.GuardedResolver(EXEC, new StubResolver(fixed), false, allowlist)
                    .resolve(InetSocketAddress.createUnresolved(host, 443));
        }

        @Test
        void shouldConnectWhenListedHostNameResolvesToPrivateAddress() throws Exception {
            assertThat(resolve("vllm.lab.test", "192.168.7.7").isSuccess()).isTrue();
        }

        @Test
        void shouldConnectWhenAnyHostNameResolvesIntoListedRange() throws Exception {
            assertThat(resolve("gpu.lab.test", "10.20.3.4").isSuccess()).isTrue();
        }

        @Test
        void shouldBlockWhenUnlistedHostNameRebindsToPrivateAddress() throws Exception {
            Future<InetSocketAddress> result = resolve("attacker.example", "192.168.7.7");

            assertThat(result.isSuccess()).isFalse();
            assertThat(result.cause()).isInstanceOf(UnknownHostException.class);
        }

        /** Its bytes start like Google Cloud's metadata /48, which once overran the IPv6 matcher. */
        @Test
        void shouldFailAtOnceWhenAHostRebindsToAnIpv4AddressShapedLikeAnIpv6Prefix() throws Exception {
            Future<InetSocketAddress> result = resolve("attacker.example", "253.32.0.206");

            assertThat(result.isDone()).isTrue();
            assertThat(result.cause()).isInstanceOf(UnknownHostException.class);
        }

        @Test
        void shouldBlockMetadataAddressEvenForListedHostName() throws Exception {
            assertThat(resolve("vllm.lab.test", "169.254.169.254").isSuccess()).isFalse();
        }
    }

    /** Each resolution reads the answer that the connection uses, so a later answer gets its own check. */
    @Test
    void shouldCheckEachResolutionWhenDnsRebindsAfterAPublicAnswer() throws Exception {
        var answers = new ArrayDeque<>(List.of(
                new InetSocketAddress(InetAddress.getByName("8.8.8.8"), 443),
                new InetSocketAddress(InetAddress.getByName("169.254.169.254"), 443)));
        var resolver = new SsrfGuardedResolverGroup.GuardedResolver(EXEC, new SequenceResolver(answers));

        assertThat(resolver.resolve(UNRESOLVED).isSuccess()).isTrue();
        var rebound = resolver.resolve(UNRESOLVED);

        assertThat(rebound.isSuccess()).isFalse();
        assertThat(rebound.cause()).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void shouldRefuseEveryAnswerWhenOneOfThemIsNotPublic() throws Exception {
        var resolver = new SsrfGuardedResolverGroup.GuardedResolver(
                EXEC,
                new SequenceResolver(new ArrayDeque<>(List.of(
                        new InetSocketAddress(InetAddress.getByName("8.8.8.8"), 443),
                        new InetSocketAddress(InetAddress.getByName("::ffff:169.254.169.254"), 443)))));

        assertThat(resolver.resolveAll(UNRESOLVED).isSuccess()).isFalse();
    }

    @Test
    void shouldLetAListedNameReachOnlyItsPrivateAnswerAtConnectTime() throws Exception {
        var list = PrivateHostAllowlist.parse(List.of("host.test"), List.of(InetAddress.getByName("10.2.0.7")));
        for (var refused : List.of("169.254.169.254", "127.0.0.1", "::1", "100.100.100.200", "10.2.0.7")) {
            assertThat(SsrfGuardedResolverGroup.blockedReason(
                            "host.test", new InetSocketAddress(InetAddress.getByName(refused), 443), false, list))
                    .as(refused)
                    .isInstanceOf(UnknownHostException.class);
        }
        assertThat(SsrfGuardedResolverGroup.blockedReason(
                        "host.test", new InetSocketAddress(InetAddress.getByName("10.20.30.40"), 443), false, list))
                .isNull();
        assertThat(SsrfGuardedResolverGroup.blockedReason(
                        "other.test", new InetSocketAddress(InetAddress.getByName("10.20.30.40"), 443), false, list))
                .isInstanceOf(UnknownHostException.class);
    }

    /** An IP literal arrives resolved. Netty would skip the resolver for it, so the guard claims nothing is. */
    @Test
    void shouldCheckAnAddressThatArrivesAlreadyResolved() throws Exception {
        var literal = new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 443);
        var resolver = new SsrfGuardedResolverGroup.GuardedResolver(
                EXEC, new StubResolver(literal), false, PrivateHostAllowlist.NONE);

        assertThat(resolver.isResolved(literal)).isFalse();
        assertThat(resolver.resolve(literal).isSuccess()).isFalse();
    }

    @Test
    void shouldRefuseThisProcessEvenAtAPublicAddress() throws Exception {
        var own = InetAddress.getByAddress(new byte[] {(byte) 192, 0, 43, 8});
        var list = PrivateHostAllowlist.parse(List.of(), List.of(own));

        assertThat(SsrfGuardedResolverGroup.blockedReason(
                        "self.example.com", new InetSocketAddress(own, 443), false, list))
                .isInstanceOf(UnknownHostException.class);
    }

    @Test
    void shouldExemptOnlyTheSimulatorsLoopbackPort() throws Exception {
        var loopback = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
        assertThat(SsrfGuardedResolverGroup.blockedReason(
                        "127.0.0.1", new InetSocketAddress(loopback, 38171), true, 38171, PrivateHostAllowlist.NONE))
                .isNull();
        assertThat(SsrfGuardedResolverGroup.blockedReason(
                        "attacker.example",
                        new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 2}), 38171),
                        true,
                        38171,
                        PrivateHostAllowlist.NONE))
                .isInstanceOf(UnknownHostException.class);
        assertThat(SsrfGuardedResolverGroup.blockedReason(
                        "sim.test", new InetSocketAddress(loopback, 5432), true, 38171, PrivateHostAllowlist.NONE))
                .isInstanceOf(UnknownHostException.class);
    }

    private record SequenceResolver(Deque<InetSocketAddress> answers) implements AddressResolver<InetSocketAddress> {
        @Override
        public boolean isSupported(SocketAddress address) {
            return true;
        }

        @Override
        public boolean isResolved(SocketAddress address) {
            return false;
        }

        @Override
        public Future<InetSocketAddress> resolve(SocketAddress address) {
            return EXEC.newSucceededFuture(answers.removeFirst());
        }

        @Override
        public Future<InetSocketAddress> resolve(SocketAddress address, Promise<InetSocketAddress> promise) {
            return promise.setSuccess(answers.removeFirst());
        }

        @Override
        public Future<List<InetSocketAddress>> resolveAll(SocketAddress address) {
            return EXEC.newSucceededFuture(List.copyOf(answers));
        }

        @Override
        public Future<List<InetSocketAddress>> resolveAll(
                SocketAddress address, Promise<List<InetSocketAddress>> promise) {
            return promise.setSuccess(List.copyOf(answers));
        }

        @Override
        public void close() {}
    }

    /** Delegate resolver that always succeeds with one fixed, already-resolved address. */
    private record StubResolver(InetSocketAddress fixed) implements AddressResolver<InetSocketAddress> {
        @Override
        public boolean isSupported(SocketAddress address) {
            return true;
        }

        @Override
        public boolean isResolved(SocketAddress address) {
            return address instanceof InetSocketAddress isa && !isa.isUnresolved();
        }

        @Override
        public Future<InetSocketAddress> resolve(SocketAddress address) {
            return EXEC.newSucceededFuture(fixed);
        }

        @Override
        public Future<InetSocketAddress> resolve(SocketAddress address, Promise<InetSocketAddress> promise) {
            return promise.setSuccess(fixed);
        }

        @Override
        public Future<List<InetSocketAddress>> resolveAll(SocketAddress address) {
            return EXEC.newSucceededFuture(List.of(fixed));
        }

        @Override
        public Future<List<InetSocketAddress>> resolveAll(
                SocketAddress address, Promise<List<InetSocketAddress>> promise) {
            return promise.setSuccess(List.of(fixed));
        }

        @Override
        public void close() {
            // no-op stub
        }
    }
}
