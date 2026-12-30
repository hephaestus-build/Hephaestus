package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class MentorAbsorptionTest {
    @Test
    void shouldResumeTheSameTransferWhenAnAcknowledgementIsLost() {
        var runtime = mock(RuntimeClient.class);
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("runtime", runtime);
        var listener = new MentorAbsorption(
                beans.getBeanProvider(RuntimeClient.class),
                mock(WorkspaceMemberships.class),
                mock(ApplicationEventPublisher.class),
                mock(EventPublicationStore.class));
        var json = new JsonMapper();
        var body = json.readTree("""
                {"op":"absorb","generation":1,"owner":{"kind":"mentor","person":"7"},"source":"9"}
                """);
        when(runtime.post("control", 11, "mentor:7", "system", 1, "PERSONAL", "absorb/9", body))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"running\"}}"))
                .thenReturn(json.readTree("{\"ok\":false,\"reason\":\"conflict\"}"))
                .thenReturn(json.readTree("{\"ok\":true,\"value\":{\"state\":\"finished\"}}"));
        var transfer = new MentorAbsorption.Transfer(11, 9, 7);
        assertThatThrownBy(() -> listener.transfer(transfer)).isInstanceOf(IllegalStateException.class);
        listener.transfer(transfer);
        verify(runtime, times(3)).post("control", 11, "mentor:7", "system", 1, "PERSONAL", "absorb/9", body);
    }
}
