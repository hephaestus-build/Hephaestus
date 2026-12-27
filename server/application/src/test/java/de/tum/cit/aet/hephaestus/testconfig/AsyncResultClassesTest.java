package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.ServletInvocableHandlerMethod;

@Tag("unit")
class AsyncResultClassesTest {

    @Test
    void springAnswersAnAsynchronousRequestWithTheListedClasses() throws Exception {
        var handler = new ServletInvocableHandlerMethod("handler", String.class.getMethod("length"));
        Method wrap = ServletInvocableHandlerMethod.class.getDeclaredMethod("wrapConcurrentResult", Object.class);
        wrap.setAccessible(true);
        var wrapped = (HandlerMethod) wrap.invoke(handler, "result");

        assertThat(List.of(
                        wrapped.getClass().getName(),
                        wrapped.getReturnValueType("result").getClass().getName()))
                .isEqualTo(AsyncResultClasses.NAMES);
    }
}
