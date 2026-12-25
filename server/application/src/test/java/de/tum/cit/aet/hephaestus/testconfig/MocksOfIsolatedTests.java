package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingJavaMailSender;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.bean.override.mockito.MockitoResetTestExecutionListener;

/**
 * Takes back what a test told the mocks of its application, and empties the application's mailbox, when its class runs
 * alone. Beside other tests, this would also take back what they told the mocks, and lose their emails.
 */
public class MocksOfIsolatedTests extends MockitoResetTestExecutionListener {

    @Override
    public void beforeTestMethod(TestContext test) {
        if (!IsolatedTests.contains(test.getTestClass())) return;
        super.beforeTestMethod(test);
        for (var mail : test.getApplicationContext()
                .getBeansOfType(CapturingJavaMailSender.class)
                .values()) {
            mail.sent().clear();
            mail.failWith(null);
        }
    }

    @Override
    public void afterTestMethod(TestContext test) {
        if (IsolatedTests.contains(test.getTestClass())) super.afterTestMethod(test);
    }
}
