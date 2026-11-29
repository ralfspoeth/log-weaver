package io.github.ralfspoeth.log.api;

import java.lang.System.Logger.Level;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Scope-wide weaving directive. Placed on a type, a {@code package-info}, or
 * a {@code module-info}, it tells the weaver to emit an entry log at
 * {@link #level()} for every method in scope that matches
 * {@link #modifiers()} and {@link #methodPattern()}. Resolution is
 * most-specific-wins: type → package → module.
 *
 * <p>{@code @LogAll} only drives the entry log; the always-on exception
 * handler is installed at the {@link Log#exceptionLevel()} default
 * ({@link Level#WARNING}). To turn return-logging on or to override the
 * exception level for a specific method, place an explicit {@link Log}
 * annotation on it.</p>
 */
@Target({ElementType.TYPE, ElementType.PACKAGE, ElementType.MODULE})
@Retention(RetentionPolicy.RUNTIME)
public @interface LogAll {

    /**
     * Access-flag mask the method must satisfy.
     * <p>{@code 0} (the default) means "any visibility, including package-private".
     * Any non-zero value applies OR-semantics: at least one of the requested
     * bits must be set on the method.</p>
     */
    int modifiers() default 0;

    /** Level used for the entry log on every matched method. */
    Level level() default Level.INFO;

    /** {@code java.util.regex} pattern the method name must match. */
    String methodPattern() default ".*";

    /**
     * Level for the {@code Throwable} catch on every matched method.
     *
     * <p>New, and until it existed a {@code @LogAll} scope had no say in this
     * at all: every matched method got a catch at {@code @Log}'s own default
     * of {@code WARNING}, and the only way to change it was to annotate each
     * method individually - which is the opposite of what a scope annotation
     * is for.
     */
    Level exceptionLevel() default Level.WARNING;

    /**
     * Whether matched methods get a {@code Throwable} catch at all.
     *
     * <p>{@code false} weaves none, which is usually what a scope wants: see
     * {@link Log#catchExceptions()} for why that is not the same as
     * {@code exceptionLevel = OFF}. A package can set this false and let the
     * handful of methods whose failures are worth a record say
     * {@code @Log(exceptionMessage = "...")} for themselves.
     *
     * <p>No {@code message()} here, deliberately. A prefix says why one call
     * mattered, and a scope has no one call to say it about.
     */
    boolean catchExceptions() default true;
}
