package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

/** An installation with two organizations, for a test of what a scheduled pass keeps between them. */
public final class TwoOrganizations {
    public static final OrganizationContext FIRST = new OrganizationContext(1, "first.test", true);
    public static final OrganizationContext SECOND = new OrganizationContext(2, "second.test", false);

    private TwoOrganizations() {}

    /** The same bean with the aspect that runs each of its organization jobs once in each organization. */
    public static <T> T visitedBy(T bean) {
        return visitedBy(bean, FIRST, SECOND);
    }

    /** The same for a job that a test builds itself, with the organizations of its database. */
    public static <T> T visitedBy(T bean, OrganizationContext... organizations) {
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("jobs", GaugeFixtures.organizations(organizations));
        var proxy = new AspectJProxyFactory(bean);
        proxy.setProxyTargetClass(true);
        proxy.addAspect(new OrganizationJobAspect(beans.getBeanProvider(OrganizationJobs.class)));
        return proxy.getProxy();
    }
}
