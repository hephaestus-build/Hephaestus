package de.tum.cit.aet.hephaestus.accounts.auth.consent;

import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The test profile omits {@link ConsentWebConfiguration}, so that a test account needs no accepted notice. This puts an
 * open gate at its place, and a test can close it for its own requests.
 */
@TestConfiguration(proxyBeanMethods = false)
public class OwnConsentGate {

    @Bean
    OpenGate openConsentGate() {
        return new OpenGate();
    }

    @Bean
    WebMvcConfigurer consentGateOfTests(OpenGate gate) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(gate);
            }
        };
    }

    /** The gate of the product stands before each request of the running test. */
    static void close(ApplicationContext beans) {
        OwnDoubles.use(beans.getBean(OpenGate.class), beans.getBean(ConsentGateInterceptor.class));
    }

    /** Lets every request pass. */
    public static class OpenGate implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            return true;
        }
    }
}
