package de.tum.cit.aet.hephaestus.testconfig;

import org.springframework.test.context.TestContext;
import org.springframework.test.context.bean.override.mockito.MockitoResetTestExecutionListener;

/**
 * Takes back what a test told the mocks of its application, when its class runs alone. Beside other tests, this would
 * also take back what they told them.
 */
public class MocksOfIsolatedTests extends MockitoResetTestExecutionListener {

    @Override
    public void beforeTestMethod(TestContext test) {
        if (IsolatedTests.contains(test.getTestClass())) super.beforeTestMethod(test);
    }

    @Override
    public void afterTestMethod(TestContext test) {
        if (IsolatedTests.contains(test.getTestClass())) super.afterTestMethod(test);
    }
}
