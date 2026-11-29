package io.github.ralfspoeth.log.api;

import java.lang.System.Logger.Level;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method for weaving. The weaver emits exactly one parameter-aware
 * log call — either before the body (when {@link #logReturn()} is {@code false},
 * the default) or before each {@code XRETURN} (when {@link #logReturn()} is
 * {@code true}) — and an always-on {@code Throwable} catch that logs the
 * exception at {@link #exceptionLevel()} and rethrows.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Log {

    /**
     * Level used for the entry log (when {@link #logReturn()} is {@code false})
     * or the return log (when {@code true}).
     */
    Level level() default Level.INFO;

    /**
     * If {@code true}, emit a return log capturing parameters plus the return
     * value, instead of an entry log capturing just the parameters.
     */
    boolean logReturn() default true;

    /**
     * Level used by the always-on {@code Throwable} catch. {@link Level#OFF}
     * keeps the catch in place but lets the JDK discard the log record.
     */
    Level exceptionLevel() default Level.WARNING;

    /**
     * Text placed in front of the synthesized message, joined with
     * {@code ": "}.
     *
     * <p>{@code @Log(message = "price list reloaded")} on
     * {@code PriceList.reload(Path)} emits
     * {@code "price list reloaded: PriceList.reload(/var/lib/prices) -> [eur, gbp, usd]"}.
     *
     * <p>The separator is always {@code ": "} and is added by the weaver, so
     * do not end the text with punctuation of your own - it would be followed
     * by the colon rather than replaced by it. Nothing here is interpreted:
     * no placeholders, no format conversions, and a {@code %} is a {@code %}.
     *
     * <p>A prefix rather than a replacement deliberately. Every record keeps
     * the shape {@code Class.method(args) -> value}, so one pattern still
     * reads them all and a tool written against them keeps working; what this
     * adds is why the call mattered. The cost is that a value cannot be placed
     * inside a sentence - {@code "imported: Importer.read(prices.csv) -> 412"}
     * is reachable and {@code "imported 412 rows from prices.csv"} is not.
     *
     * <p>Empty means the synthesized message alone, which is the default.
     */
    String message() default "";

    /**
     * Text placed in front of the throwable's own message in the exception
     * log, joined with {@code ": "}.
     *
     * <p>{@code @Log(exceptionMessage = "could not reload the price list")} emits
     * {@code "could not reload the price list: /var/lib/prices is not a directory"}.
     * The throwable is still passed to the logger, so the stack trace is there
     * whatever this says.
     *
     * <p>Not interpreted, same as {@link #message()}. Empty means the
     * throwable's message alone, which is what was logged before this existed.
     */
    String exceptionMessage() default "";

    /**
     * Whether to wrap the body in a {@code Throwable} catch at all.
     *
     * <p>There are three states, and the middle one is easy to miss:
     *
     * <ul>
     *   <li>{@code exceptionLevel} at a real level - woven, and it logs.</li>
     *   <li>{@code exceptionLevel = OFF} - woven and silent, and it can be
     *       turned back on by changing the logging configuration at run time,
     *       since the call is made and the JDK discards it.</li>
     *   <li>{@code catchExceptions = false} - not woven. No entry in the
     *       exception table, no call, and nothing to re-enable, because there
     *       is nothing there.</li>
     * </ul>
     *
     * <p>The last is what a codebase split into many small methods wants for
     * most of them: an exception passing through four frames would otherwise
     * be logged four times, each at {@code WARNING}, with the frame that
     * handles it logging it a fifth.
     */
    boolean catchExceptions() default true;
}
