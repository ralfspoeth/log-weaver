# log-weaver

Bytecode-level logging weaver for `java.lang.System.Logger`, driven by the
annotations from [log-api](https://github.com/ralfspoeth/log-api)
(`@Log`, `@LogAll`).

The goal is to get the mechanics of logging out of the source. A class that
logs normally declares a `private static final System.Logger LOG`, and then
`LOG.log(DEBUG, …)` calls appear wherever somebody wanted to see something —
each one a line of plumbing in the middle of the logic, and each one a
decision about wording and level made in isolation. Neither the field nor the
calls say anything about what the code does.

An annotation on the declaration says it instead: this method is worth a DEBUG
record, with its parameters and its result. The records are woven into the
class file during the build, so the source keeps none of it, and they are
lazy, so an unenabled level costs a branch. No third-party logging facade is
pulled in — the records go to `java.lang.System.Logger`, which is in the JDK.

What it asks of a design is smaller methods. A method worth annotating is one
whose parameters and return value are small values and whose name means
something, which is a pressure worth having.

The project is a multi-module Maven build:

| module                    | what it ships                                                                               |
|---------------------------|---------------------------------------------------------------------------------------------|
| `log-api`                 | the `@Log` / `@LogAll` annotation types — the only thing user code needs to compile against |
| `log-weaver-core`         | the transformation engine — no build-tool dependencies, embeddable                          |
| `log-weaver-maven-plugin` | a thin `@Mojo` wrapper that runs the core during `process-classes`                          |
| `log-weaver-agent`        | a Java agent that runs the core as a `ClassFileTransformer` at class-load time              |
| `log-weaver-testkit`      | a recording `System.LoggerFinder` for asserting on what was emitted, in tests               |
| `log-weaver-bom`          | Bill of Materials — import once, reference any of the above without specifying a version    |

The core is the single source of truth for the transformation; the Maven
plugin and the agent are just glue around it. All modules share the same
version and release together.

## BOM

Import the BOM once to keep all log-weaver artifacts in sync:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.ralfspoeth</groupId>
            <artifactId>log-weaver-bom</artifactId>
            <version>1.2.1</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <!-- versionless: BOM provides it -->
    <dependency>
        <groupId>io.github.ralfspoeth</groupId>
        <artifactId>log-api</artifactId>
    </dependency>
</dependencies>
```

The Maven plugin and the agent jar are also covered, so a `<plugin>` block
or `-javaagent` reference can use the same managed version through
`${log-weaver.version}` if you set one yourself.

## How it works

The Maven plugin runs in the `process-classes` phase, after
`maven-compiler-plugin` has produced `*.class` files. For every class under
`${project.build.outputDirectory}`:

1. It scans `module-info.class` and every `package-info.class` once for
   `@LogAll` configuration (these become "scope defaults").
2. For each regular class it parses the bytecode via the JDK's
   `java.lang.classfile` API and looks for `@Log` on methods plus an effective
   `@LogAll` for the class.
3. If anything matches, the class is rewritten in place:
   - A synthetic `private static final System.Logger $logweaver$LOGGER` field
     is added (named after the class' fully-qualified name). In an interface it
     is `public static final` instead — JVMS 4.5 permits nothing else there.
   - Either a fresh `<clinit>` is generated, or the existing one is prepended
     with `$logweaver$LOGGER = System.getLogger("<fqcn>");`.
   - Each annotated method gets exactly **one** parameter-aware log call —
     entry vs. return is mutually exclusive:
     - `logReturn = false`: a single entry log before the body,
       capturing the (boxed) parameters.
     - `logReturn = true` (the default): a single return log before each `XRETURN`,
       capturing the parameters and (for non-void methods) the return value.
   - On top of that, the body is **always** wrapped in a `Throwable` catch
     that calls `logger.log(exceptionLevel, t.getMessage(), t)` and re-throws.
     `exceptionLevel` defaults to `WARNING`; setting it to `OFF` keeps the
     catch in place but lets the JDK discard the log call.
   - The `@Log` annotation is stripped after weaving, so a re-run is a no-op.
     The *attribute* is removed; the constant-pool entries naming it are not,
     because the writer copies the pool it parsed. Nothing resolves an
     unreferenced entry, so it costs nothing at run time - but `strings` on a
     woven class still names log-api, and `jdeps`, which reads constant pools,
     will report a dependency the code does not have. A module that minds
     declares `requires static io.github.ralfspoeth.log.api`, which it would
     declare anyway for compiling against the annotations.

     Removing them needs a fresh constant pool, which rebuilds every method
     rather than copying the untouched ones, which regenerates every stack map,
     which needs a `ClassHierarchyResolver` able to resolve everything the
     class mentions - its own nested types and then its whole compile
     classpath. That is a classpath parameter on the core and the agent both,
     bought for a pool entry nobody loads. It was tried in 1.3 and taken back
     out.

### Saying why a call mattered

`@Log(message = "...")` puts text in front of the synthesized message, joined
with `": "`:

```java
@Log(message = "price list reloaded")
List<String> reload(Path dir) { ... }

// price list reloaded: PriceList.reload(/var/lib/prices) -> [eur, gbp, usd]
```

`exceptionMessage` does the same for the handler, in front of the throwable's
own message. The throwable still goes to the logger either way, so the stack
trace is there whatever the text says.

**A prefix, not a template, and that is the design rather than a limitation.**
Every record keeps the shape `Class.method(args) -> value`, so one pattern
still reads them all and a tool written against them keeps working; the prefix
adds intent on top. The cost is that a value cannot be placed inside a
sentence — `imported: Importer.read(prices.csv) -> 412` is reachable and
`imported 412 rows from prices.csv` is not. A replacement template would have
allowed the second and, with it, a different shape at every call site.

Nothing in either text is interpreted: no placeholders, no conversions, and a
`%` is a `%`. The prefix is loaded as its own constant and concatenated around
the `String.formatted` call rather than prepended to the template, which is
what makes that true — there is nothing to escape and nothing to validate.

The separator is always `": "` and the weaver adds it, so do not end the text
with punctuation of your own: it would be followed by the colon rather than
replaced by it. Fixed rather than inferred, because a reader asking "why the
colon and not a semicolon" has no good answer, and because something parsing
these later wants one separator and not a guess.

### Turning the exception handler off

Three states, and the middle one is easy to miss:

| setting                       | woven? | logs? | recoverable at run time |
|-------------------------------|--------|-------|-------------------------|
| `exceptionLevel = WARNING`    | yes    | yes   | —                       |
| `exceptionLevel = OFF`        | yes    | no    | yes — the call is made and the JDK discards it, so logging configuration can re-enable it |
| `catchExceptions = false`     | no     | no    | no — there is nothing there |

`catchExceptions = false` is what a codebase split into many small methods
wants for most of them. An exception passing through four annotated frames is
otherwise logged four times, each at `WARNING`, with the frame that handles it
logging it a fifth.

`@LogAll` carries `exceptionLevel` and `catchExceptions` too, and until 1.2 it
carried neither: every matched method took `@Log`'s own default of `WARNING`
and the only way to change it was to annotate each method individually, which
is the opposite of what a scope annotation is for. A package can now set
`catchExceptions = false` and let the handful of methods whose failures are
worth a record say so for themselves.

It carries no `message()`, deliberately: a prefix says why one call mattered,
and a scope has no one call to say it about.

Lazy formatting is preserved: the parameter-aware log call builds a
`Supplier<String>` through `invokedynamic`
(`LambdaMetafactory.metafactory`) and calls
`Logger.log(Level, Supplier<String>)`. The `Supplier` captures the (boxed)
parameters and only formats the message when the underlying handler decides
the record is loggable.

Varargs are unpacked into individual elements rather than rendered as the
array's identity hash. A class with any varargs methods picks up a small
synthetic helper `$logweaver$va(String, String) -> String` that strips
the surrounding `[`/`]` from `Arrays.toString` output and, when the
array is empty, drops the leading separator too — so
`foo(2, "a", "b")` shows up as `Cls.foo(2, a, b)` and `foo(2)` (empty
varargs after a regular param) shows up as `Cls.foo(2)` — no trailing
comma.

## Asserting on what was emitted

`log-weaver-testkit` ships a `System.LoggerFinder` that records log calls
instead of printing them, so a test can check what the weaver produced without
a logging backend in the way — no level mapping, and the message and throwable
arrive exactly as the woven code passed them.

```xml
<dependency>
    <groupId>io.github.ralfspoeth</groupId>
    <artifactId>log-weaver-testkit</artifactId>
    <scope>test</scope>
</dependency>
```

The module declares the `provides` itself, because a service provider is
declared by the module that supplies it — so a consumer needs no `provides`
clause of its own, only a `requires`:

```java
open module com.example.test {
    requires com.example;
    requires org.junit.jupiter.api;
    requires io.github.ralfspoeth.log.weaver.testkit;
}
```

```java
@BeforeEach
void quiet() {
    RecordingLoggerFinder.reset(Level.DEBUG);
}

@Test
void theWovenCallAndItsFailureAreLogged() {
    assertThrows(IllegalStateException.class, () -> subject.explode("x"));

    // the always-on Throwable catch logs t.getMessage() with the throwable
    assertTrue(RecordingLoggerFinder.at(Level.WARNING).stream()
            .anyMatch(e -> e.threw(IllegalStateException.class)));
}
```

Three things follow from how the JDK loads a finder, and they are constraints
rather than choices:

- **One finder per JVM, resolved once and cached.** There is no swapping it
  between tests, so the recorder's state is static and a test states its
  threshold up front via `reset`.
- **It replaces the backend for the whole test JVM**, so other libraries' records
  land in the recorder too. `from(Class)` filters to one woven class.
- **Exactly one provider.** A second `System.LoggerFinder` on the module path
  makes the JDK raise a `ServiceConfigurationError`.

A suppressed level records nothing *and* never builds its message: the lazy
`Supplier` is only invoked once `isLoggable` passes, which is handled by
`System.Logger`'s default methods.

## Requirements

- JDK 25 (the plugin uses the stabilised `java.lang.classfile` API).
- Maven 3.9+.
- `log-api` on the **runtime classpath** — `log-weaver` reads its annotation
  defaults reflectively at plugin startup, so any future change to
  `@Log`/`@LogAll` defaults takes effect automatically.

## Quick start — Maven plugin

Add the plugin to the project that should be woven, plus the `log-api`
dependency for the annotations themselves:

```xml
<dependencies>
    <dependency>
        <groupId>io.github.ralfspoeth</groupId>
        <artifactId>log-api</artifactId>
        <version>1.2.1</version>
    </dependency>
</dependencies>

<build>
    <plugins>
        <plugin>
            <groupId>io.github.ralfspoeth</groupId>
            <artifactId>log-weaver-maven-plugin</artifactId>
            <version>1.2.1</version>
            <executions>
                <execution>
                    <goals>
                        <goal>weave</goal>
                    </goals>
                </execution>
            </executions>
        </plugin>
    </plugins>
</build>
```

The default execution binds to `process-classes`, so a plain `mvn package`
is enough.

## Quick start — Java agent

The `log-weaver-agent` module produces a shaded jar with a `Premain-Class`
manifest entry, so a single `-javaagent` flag suffices:

```sh
java -javaagent:/path/to/log-weaver-agent-<version>.jar \
     -cp app.jar:log-api-<version>.jar \
     com.example.Main
```

`log-api` only needs to be on the *application* classpath — the agent jar
itself shades `log-weaver-core` so it can stand alone.

The agent installs a `ClassFileTransformer` that calls
`LogWeaverCore.transformClass` on every loaded class outside the JDK and the
agent's own packages. `@LogAll` scope resolution is best-effort: when
transforming `pkg.A`, the agent asks the class's `ClassLoader` for the
`pkg/package-info.class` and (for named modules) `module-info.class`
resources, parses them once, and caches the results.

Limitations versus the Maven plugin:

- Classes loaded before the agent attaches (a few JDK internals, the agent
  itself) can't be transformed.
- Transformation runs once per JVM start rather than once at build time.
- A class without a discoverable `package-info.class` simply doesn't get
  the package scope — `@Log` and class-level `@LogAll` still work normally.

## The annotations

### `@Log` (per method)

```java
@Log                                          // entry log (params) at INFO;
                                              // exception handler at WARNING
String greet(String name) {
    // ...
}

@Log(level = ERROR, logReturn = false)        // log call, not the result
                                              // at ERROR; no entry log
int compute(int x) {
    // ...
}

@Log(exceptionLevel = OFF)                    // entry log; the catch is still
                                              // installed but Level.OFF makes
                                              // the JDK drop the log record
void fireAndForget() {
    // ...
}
```

Entry vs. return is mutually exclusive: `logReturn = true` *replaces* the
entry log with a return log rather than emitting both. The exception
handler is always installed.

The values are resolved at weave-time by reading the annotation class'
`getDefaultValue()`s, so the table above mirrors whatever `log-api` ships.

### `@LogAll` (per type, package, or module)

```java
// On a class — apply to every public method whose name starts with "do":
@LogAll(modifiers = Modifier.PUBLIC, methodPattern = "do.*")
public class Service {
    // ...
}

// On a package — applies to every class in this package
//   (file: package-info.java)
@LogAll(level = DEBUG)
package com.example.app;

// On a module — applies to every package in this module
//   (file: module-info.java)
@LogAll
module com.example.app {
    // ...
}
```

`@LogAll` drives the **entry log** at its declared level. The
always-on exception handler is installed too, at the `@Log` default
level (WARNING). To switch to return-logging on a specific method, or to
override the exception level, place an explicit `@Log` on that method.

#### Resolution order

For each method:

1. A method-level `@Log` wins outright.
2. Otherwise, the most-specific `@LogAll` that **matches** the method applies:
   class-level → package-info → module-info.
3. Otherwise, the method is left alone.

A method "matches" a `@LogAll` when:
- it is not `<init>` or `<clinit>`,
- it is not `abstract`/`native`/synthetic/bridge,
- its access flags satisfy `modifiers` (the value `0` means "any visibility",
  otherwise OR-semantics: at least one of the requested bits must be set),
- its name matches `methodPattern` (a `java.util.regex` pattern; default `.*`).

#### What a package or module scope does not reach

Since **0.13**, a `@LogAll` inherited from a `package-info` or a `module-info`
skips three kinds of type. A `@LogAll` written *on* the type still applies to it,
whatever kind it is — the exclusions are about blanket rules whose author never
saw the members they would sweep up, not about what the weaver is able to do.

| Kind                                                    | Why                                                                                                                                                                                   |
|---------------------------------------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **interfaces**                                          | Methods are abstract, `default` or `static`; only the last two have a body. Weaving one also means a logger field in an interface, where JVMS 4.5 permits only `public static final`. |
| **records**                                             | Accessors, `equals`, `hashCode`, `toString` and the canonical constructor are generated, so weaving them logs the compiler's work rather than the author's.                           |
| **package-private permitted subtypes of a sealed type** | A sealed hierarchy with hidden cases is one where the interface answers the question and the cases are how; instrumenting a case logs what its package deliberately kept to itself.   |

The third is decided from the *supertype*: no class can tell from its own bytes
that it is permitted, so the names are collected while the classes directory is
scanned for scopes. The Java agent sees one class at a time and therefore cannot
collect them — under the agent that exclusion does not fire, while the other two
do.

## Generated artifacts

For `pkg.Cls.foo(int, String) -> int` with `@Log(logReturn = true)`,
the woven class contains:

| element | name                          | shape                                                                                       |
|---------|-------------------------------|---------------------------------------------------------------------------------------------|
| field   | `$logweaver$LOGGER`           | `private static final System.Logger`                                                        |
| helper  | `lambda$logweaver$foo$<hash>` | `(Integer, String, Integer) -> String` (return message: params + boxed result)              |
| helper  | `$logweaver$va`               | `(String, String) -> String` — added once per class when any woven method takes varargs     |

For the same method declared as `@Log` (logReturn set to `false`), the
single helper would instead be `(Integer, String) -> String` and would
format the entry message.

Helper names include a hash of the method descriptor so overloads stay
distinct, and so a re-run can detect "already woven" methods and skip them.
There is exactly one helper per woven method.

The default messages are synthesized as
`<SimpleClassName>.<method>(%s, …)` for entry logs and
`<SimpleClassName>.<method>(%s, …) -> %s` (or `-> void`) for return logs —
there is no per-method "message" attribute on `@Log`.

## Idempotency

Two layers protect against double-weaving:

- The `@Log` annotation is stripped after a successful weave.
- The synthetic helper name is deterministic, so even if a class is woven and
  then has `@Log` re-added at source level, the second weaver pass will see
  the existing helper and skip the method.

Running `mvn process-classes` twice in a row produces byte-identical
`.class` files.

## Building & testing

```sh
mvn clean verify
```

Tests build their input classes directly through `java.lang.classfile`, so
the plugin is self-contained and does not need a separate fixture project.
Surefire is configured to redirect test output to files (see `pom.xml`),
which makes interleaved log lines from concurrent fixtures readable.

## Project layout

```
log-weaver/                              parent POM (packaging=pom)
├── log-api/
│   └── src/main/java/.../api/
│       ├── Log.java                     @Target(METHOD)
│       └── LogAll.java                  @Target(TYPE, PACKAGE, MODULE)
├── log-weaver-core/
│   └── src/main/java/.../core/
│       ├── LogWeaverCore.java           transformClass / scanScopes /
│       │                                weaveDirectory / readScopeConfig
│       ├── Scopes.java                  public record
│       └── LogAllConfig.java            public record
├── log-weaver-maven-plugin/
│   └── src/main/java/.../maven/
│       └── WeaveMojo.java               @Mojo "weave" → LogWeaverCore.weaveDirectory
├── log-weaver-agent/
│   └── src/main/java/.../agent/
│       └── LogWeaverAgent.java          premain + ClassFileTransformer
│                                        → LogWeaverCore.transformClass
├── log-weaver-testkit/
│   └── src/main/java/.../testkit/
│       └── RecordingLoggerFinder.java   System.LoggerFinder, registered as a
│                                        service by this module's module-info
└── log-weaver-bom/
    └── pom.xml                          dependencyManagement for all of the above
```

Tests live in `log-weaver-core/src/test/...LogWeaverCoreTest.java`. They
build their input classes directly through `java.lang.classfile`, so the
core is self-contained and doesn't need a fixture project.

## License

Released under the [MIT License](LICENSE) — © 2026 Ralf Spöth.
