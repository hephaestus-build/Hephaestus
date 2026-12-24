package de.tum.cit.aet.hephaestus.testconfig;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A double that asks the bean of this field until the running test tells it otherwise, for this test alone ({@link
 * OwnDoubles}). An answer of a test calls {@link OwnDoubles#real} in place of {@code callRealMethod}. The double sees no
 * call that the bean makes to itself: a rule for such a method needs {@link OwnDoubles#use} with a bean of its own.
 */
@Autowired
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OwnSpy {}
