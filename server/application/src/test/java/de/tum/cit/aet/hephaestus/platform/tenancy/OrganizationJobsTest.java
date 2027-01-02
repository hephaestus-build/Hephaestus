package de.tum.cit.aet.hephaestus.platform.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.modulith.events.ApplicationModuleListener;

@Tag("unit")
class OrganizationJobsTest {
    private static final OrganizationContext FIRST = new OrganizationContext(11, "first.example", true);
    private static final OrganizationContext SECOND = new OrganizationContext(22, "second.example", false);

    @Test
    void shouldDeliverAnInstallationChangeWithoutThePublisherAndReportFailureAfterTheLastVisit() {
        var calls = new ArrayList<Long>();
        var jobs = spy(new OrganizationJobs(mock()));
        doReturn(List.of(FIRST, SECOND)).when(jobs).active();
        FIRST.bind()
                .run(() -> OrganizationJobs.workspace(21L).run(() -> {
                    assertThatThrownBy(() -> jobs.onInstallationChange(() -> {
                                assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
                                var organization = OrganizationJobs.requireCurrent();
                                calls.add(organization.id());
                                if (organization.first()) throw new IllegalStateException("first failed");
                            }))
                            .hasRootCauseMessage("first failed");
                    assertThat(calls).containsExactly(11L, 22L);
                    assertThat(OrganizationJobs.requireCurrent()).isEqualTo(FIRST);
                    assertThat(OrganizationJobs.currentWorkspace()).contains(21L);
                }));
    }

    @Test
    void shouldReturnTheResultOfEachOrganizationAlsoOfASuspendedOneWithoutTheCallersScope() {
        var stored = mock(StoredOrganizations.class);
        when(stored.active()).thenReturn(List.of(FIRST));
        when(stored.all()).thenReturn(List.of(FIRST, SECOND));
        var jobs = new OrganizationJobs(stored);

        var visited = FIRST.bind()
                .call(() -> OrganizationJobs.workspace(21L)
                        .call(() -> jobs.inEveryOrganization(() -> {
                            assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
                            return OrganizationJobs.requireCurrent().id();
                        })));

        assertThat(visited).containsExactly(11L, 22L);
    }

    @Test
    void shouldRunEveryOrganizationEvenAfterFailureAndNeverLeaveItOnTheThread() {
        var calls = new ArrayList<Long>();
        var worker = worker(calls);
        assertThatThrownBy(worker::tick)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("first failed");
        assertThat(calls).containsExactly(11L, 22L);
        assertThat(OrganizationContext.current()).isEmpty();
        SECOND.bind().run(worker::tick);
        assertThat(calls).containsExactly(11L, 22L, 22L);
    }

    @Test
    void shouldBindThePublisherBeforeTheHandlerReadsAndClearTheWorkerOnReturn() throws Exception {
        var calls = new ArrayList<Long>();
        var worker = worker(calls);
        var tasks = OrganizationJobs.taskDecorator();
        try (var pool = Executors.newSingleThreadExecutor()) {
            for (var organization : List.of(FIRST, SECOND)) {
                Runnable delivery = organization.bind().call(() -> tasks.decorate(() -> worker.on(1L)));
                pool.submit(delivery).get();
                assertThat(pool.submit(OrganizationContext::current).get()).isEmpty();
            }
        }
        assertThatThrownBy(() -> worker.on(1L)).isInstanceOf(IllegalStateException.class);
        assertThat(calls).containsExactly(11L, 22L);
    }

    @Test
    void queueWorkerBindsTheWorkspaceOfTheJobInsteadOfTheRequestThatWokeIt() throws Exception {
        var tasks = OrganizationJobs.queueTaskDecorator();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var wake = FIRST.bind()
                    .call(() -> OrganizationJobs.workspace(21L)
                            .call(() -> tasks.decorate(() -> {
                                assertThat(OrganizationJobs.requireCurrent()).isEqualTo(FIRST);
                                assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
                                OrganizationJobs.workspace(22L)
                                        .run(() -> assertThat(OrganizationJobs.currentWorkspace())
                                                .contains(22L));
                            })));
            pool.submit(wake).get();
            assertThat(pool.submit(OrganizationContext::current).get()).isEmpty();
        }
    }

    @Test
    void workspaceJobDoesNotSwitchOrLeaveItsWorkspaceOnTheWorker() {
        FIRST.bind().run(() -> {
            OrganizationJobs.workspace(21L).run(() -> {
                assertThat(OrganizationJobs.currentWorkspace()).contains(21L);
                assertThatThrownBy(() -> OrganizationJobs.workspace(22L)).isInstanceOf(IllegalStateException.class);
            });
            assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
        });
    }

    @Test
    void aStepWithNoWorkspaceSaysSoToItsTasksAndEntersNoWorkspace() {
        FIRST.bind().run(() -> {
            assertThat(OrganizationJobs.bound()).isEmpty();
            OrganizationJobs.noWorkspace().run(() -> {
                var task = OrganizationJobs.captureSupplier(OrganizationJobs::bound);
                assertThat(CompletableFuture.supplyAsync(task).join()).contains(OrganizationJobs.NO_WORKSPACE);
                assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
                assertThatThrownBy(() -> OrganizationJobs.workspace(21L)).isInstanceOf(IllegalStateException.class);
            });
            OrganizationJobs.workspace(21L)
                    .run(() -> assertThatThrownBy(OrganizationJobs::noWorkspace)
                            .isInstanceOf(IllegalStateException.class));
        });
    }

    @Test
    void shouldCarryTheWorkspaceAcrossAllTaskTypesAndRefuseAnotherScope() throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            FIRST.bind()
                    .call(() -> OrganizationJobs.workspace(21L).call(() -> {
                        Runnable task = OrganizationJobs.capture(() ->
                                assertThat(OrganizationJobs.currentWorkspace()).contains(21L));
                        var call = OrganizationJobs.captureCall(OrganizationJobs::currentWorkspace);
                        var credentials = OrganizationJobs.captureSupplier(OrganizationJobs::currentWorkspace);
                        pool.submit(task).get();
                        assertThat(pool.submit(call).get()).contains(21L);
                        assertThat(pool.submit(credentials::get).get()).contains(21L);
                        assertThat(pool.submit(OrganizationJobs::currentWorkspace)
                                        .get())
                                .isEmpty();
                        return null;
                    }));
        }
        var task = FIRST.bind()
                .call(() -> OrganizationJobs.workspace(21L)
                        .call(() -> OrganizationJobs.captureSupplier(OrganizationJobs::currentWorkspace)));
        assertThatThrownBy(() -> OrganizationJobs.workspace(22L).call(task::get))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldDeliverAStoredEventInTheWorkspaceThatItNames() {
        var calls = new ArrayList<Long>();
        var worker = worker(calls);
        FIRST.bind().run(() -> {
            worker.on(new Changed(21L));
            OrganizationJobs.workspace(22L).run(() -> worker.on(new Changed(22L)));
            OrganizationJobs.noWorkspace().run(() -> worker.on(new Changed(23L)));
            assertThat(OrganizationJobs.bound()).isEmpty();
        });
        assertThat(calls).containsExactly(21L, 22L, OrganizationJobs.NO_WORKSPACE);
    }

    private static Worker worker(List<Long> calls) {
        var jobs = mock(OrganizationJobs.class);
        when(jobs.active()).thenReturn(List.of(FIRST, SECOND));
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("jobs", jobs);
        var proxy = new AspectJProxyFactory(new Worker(calls));
        proxy.addAspect(new OrganizationJobAspect(beans.getBeanProvider(OrganizationJobs.class)));
        return proxy.getProxy();
    }

    static class Worker {
        private final List<Long> calls;

        Worker(List<Long> calls) {
            this.calls = calls;
        }

        @OrganizationJob
        public void tick() {
            var organization = OrganizationJobs.requireCurrent();
            calls.add(organization.id());
            if (organization.first()) throw new IllegalStateException("first failed");
        }

        @ApplicationModuleListener
        public void on(Long id) {
            calls.add(OrganizationContext.current().orElseThrow().id());
        }

        @ApplicationModuleListener
        public void on(Changed event) {
            calls.add(OrganizationJobs.bound().orElseThrow());
        }
    }

    private record Changed(long workspaceId) {}
}
