package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest.FirstOrganization;
import java.lang.reflect.Method;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor.Invocation;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.junit.jupiter.api.extension.TestInstances;

@Tag("unit")
class ServiceWorkspaceTest {
    private final FirstOrganization extension = new FirstOrganization();
    private final ExtensionContext context = mock();
    private final ReflectiveInvocationContext<Method> method = mock();
    private final OrganizationContext organization = new OrganizationContext(1, "first.example.org", true);

    private void caller(ServiceWorkspace caller, String name) throws ReflectiveOperationException {
        TestInstances instances = mock();
        when(instances.findInstance(ServiceWorkspace.class)).thenReturn(Optional.of(caller));
        when(context.getRequiredTestInstances()).thenReturn(instances);
        when(context.getRequiredTestInstance()).thenReturn(caller);
        when(context.getRequiredTestClass()).thenAnswer(call -> ServiceWorkspaceTest.class);
        when(context.getRequiredTestMethod()).thenReturn(getClass().getDeclaredMethod(name));
    }

    @Test
    void bindsAfterSetupAndReleasesBeforeCleanup() throws Throwable {
        caller(() -> 17, "bindsAfterSetupAndReleasesBeforeCleanup");
        organization.bind().call(() -> {
            extension.interceptBeforeEachMethod(this::unbound, method, context);
            extension.interceptTestMethod(
                    () -> {
                        assertThat(OrganizationJobs.currentWorkspace()).contains(17L);
                        return null;
                    },
                    method,
                    context);
            extension.interceptAfterEachMethod(this::unbound, method, context);
            return null;
        });
    }

    private @Nullable Void unbound() {
        assertThat(OrganizationJobs.currentWorkspace()).isEmpty();
        return null;
    }

    @Test
    void keepsAnExplicitWorkspaceForAParameterizedInvocation() throws Throwable {
        caller(() -> 17, "keepsAnExplicitWorkspaceForAParameterizedInvocation");
        organization
                .bind()
                .call(() -> OrganizationJobs.workspace(29).call(() -> {
                    extension.interceptTestTemplateMethod(
                            () -> {
                                assertThat(OrganizationJobs.currentWorkspace()).contains(29L);
                                return null;
                            },
                            method,
                            context);
                    return null;
                }));
    }

    @Test
    @UnboundEntryPoint
    void refusesToSupplyTheWorkspaceOfAnEntryPoint() throws ReflectiveOperationException {
        caller(() -> 17, "refusesToSupplyTheWorkspaceOfAnEntryPoint");
        assertThatThrownBy(() -> extension.interceptTestMethod(this::unbound, method, context))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("@UnboundEntryPoint cannot use ServiceWorkspace");
    }

    @Test
    @UnboundEntryPoint
    void keepsANestedEntryPointWithoutTheWorkspaceOfTheClassAroundIt() throws Throwable {
        caller(() -> 17, "keepsANestedEntryPointWithoutTheWorkspaceOfTheClassAroundIt");
        when(context.getRequiredTestInstance()).thenReturn(this);
        Invocation<@Nullable Void> entryPoint = mock();
        when(entryPoint.proceed()).thenAnswer(call -> unbound());

        extension.interceptTestMethod(entryPoint, method, context);

        verify(entryPoint).proceed();
    }
}
