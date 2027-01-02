package de.tum.cit.aet.hephaestus.operations.health.webvitals;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.WebVitalsMetrics;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.platform.web.PayloadSizeFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** The report allows 40 measurements, but the server checks that only after it read the body, so the body is bounded. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty(WebVitalsMetrics.ENABLED)
public class WebVitalsHttpConfiguration {

    /** 40 measurements of at most 130 bytes each fit in about 5 KiB. */
    static final long MAX_REPORT_BYTES = 8 * 1024;

    @Bean
    FilterRegistrationBean<PayloadSizeFilter> webVitalsPayloadSizeFilter() {
        var registration = new FilterRegistrationBean<>(new PayloadSizeFilter(MAX_REPORT_BYTES));
        registration.addUrlPatterns(ApiPath.of("/web-vitals"));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
