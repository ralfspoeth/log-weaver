# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.2.1] — 2026-12-09

A patch, and the first release here with a third component: it corrects what the README says this project is for
and changes nothing in the artifacts. No annotation member was added, the weaving is byte-for-byte what 1.2
produced, and code built against 1.2 needs no attention.

### Changed

- **The parent moves from `plumbum` 3.0.4 to 3.0.6**, which bumps plugin versions and makes
  `versions-maven-plugin` report final releases only. Build infrastructure: nothing in any published artifact
  differs because of it.

### Documented
- **The README said the point was avoiding `if (logger.isLoggable(…))`, which was never the point.** That
  boilerplate is a consequence of the logging configuration, not of writing a logger call, and a reader who
  arrived expecting a guard-removal tool was being told the wrong thing about why this exists. What the project is
  for is getting the mechanics out of the source: the `private static final System.Logger LOG` that every logging
  class declares, and the `LOG.log(DEBUG, …)` calls that accumulate in the middle of the logic, each one a wording
  and a level decided in isolation and none of them saying what the code does.

  The opening now says that, and says the design pressure it implies: a method worth annotating is one whose
  parameters and return value are small values and whose name means something, so the tool pushes toward smaller
  methods with the level visible on the declaration. The claim about `System.Logger` and no third-party facade is
  kept, being true and worth knowing early. The one other mention of `isLoggable` stays where it is - it describes
  how the woven `Supplier` avoids its own cost, which is a fact about the mechanism rather than a statement of
  purpose.

- **Why a woven class still names log-api in its constant pool.** Stripping `@Log` removes the attribute and not
  the UTF8 entries describing it, because the writer copies the pool it parsed. Nothing resolves an unreferenced
  entry, so it costs nothing at run time; `strings` and `jdeps` see it, and a module that minds declares
  `requires static`, which it needs anyway to compile.

  Removing it was tried with a fresh constant pool and taken back out. A new pool rebuilds every method instead of
  copying the untouched ones, which regenerates every stack map, which needs a `ClassHierarchyResolver` able to
  resolve everything the class mentions - its own nested types first, then its compile classpath. Weaving a servlet
  failed with `Could not resolve class XldrServlet$Outcome$Accepted`, and the fix would be a classpath parameter on
  the core and the agent both. That is a real dependency in a tool whose appeal is needing nothing, bought for a
  pool entry nobody loads.

## [1.2] — 2026-11-29

### Added
- **`@Log(message = "...")`** puts text in front of the synthesized message,
  joined with `": "`, so a record can say why the call mattered:
  `price list reloaded: PriceList.reload(/var/lib/prices) -> [eur, gbp, usd]`.

  A prefix rather than a replacement template. Every record keeps the shape
  `Class.method(args) -> value`, so one pattern still reads them all and
  something parsing them later keeps working; the cost is that a value cannot be
  placed inside a sentence. A template would have bought that and, with it,
  a different shape at every call site.

  Nothing in the text is interpreted. It is loaded as its own constant and
  concatenated *around* the `String.formatted` call rather than prepended to the
  template, so a `%` in prose is a `%` — there is nothing to escape, and
  therefore no arity or conversion checking to get wrong.

- **`@Log(exceptionMessage = "...")`**, the same in front of the throwable's own
  message. Plain concatenation in the handler rather than a `Supplier`: a prefix
  needs no interpolation and `getMessage()` was already eager there. The
  throwable still reaches the logger, so the stack trace is unaffected by what
  the text says.

- **`@Log(catchExceptions = false)`** and **`@LogAll(catchExceptions = false)`**
  weave no handler at all — no entry in the exception table, no call, no string
  built. Which is not what `exceptionLevel = OFF` does: that keeps the handler
  and the call and lets the JDK discard the record, so logging configuration can
  turn it back on at run time. This leaves nothing to turn on.

  It exists because the annotation pushes towards small methods, and an
  exception passing through four of them was logged four times at `WARNING`,
  with the frame that handled it logging a fifth.

- **`@LogAll(exceptionLevel = ...)`**, which it should have had from the start.
  Every matched method took `@Log`'s own default of `WARNING` and the only way
  to change that was to annotate each method individually — the opposite of what
  a scope annotation is for.

  No `message()` on `@LogAll`: a prefix says why one call mattered, and a scope
  has no one call to say it about.

## [1.1] — 2026-10-23

### Added
- **`log-weaver-testkit`**, a recording `System.LoggerFinder` for asserting on
  what the weaver emitted. It replaces `System.Logger`'s default backend for the
  test JVM, so a test sees `System.Logger.Level` as annotated — no mapping to a
  backend's own levels — and gets the message and throwable exactly as the woven
  code passed them. Depends on nothing but the JDK: no logging backend, and no
  assertion library, so it works with any test framework.

  The module declares the `provides` itself, so a consumer adds the test-scoped
  dependency and a `requires` and is done. Three constraints come from the JDK
  rather than from the design: a finder is resolved once per JVM and cached, so
  the recorder's state is static and a test calls `reset(Level)` to state its
  threshold; it replaces the backend for the entire test JVM, so `from(Class)`
  exists to filter to one woven class; and a second `System.LoggerFinder`
  provider raises a `ServiceConfigurationError`.

## [1.0] — 2026-09-18

First stable release. No API changes since 0.13; the version bump signals that
`@Log` / `@LogAll` semantics, the Maven-plugin goal, and the agent's manifest
contract are now considered stable under SemVer.

### Fixed
- **Empty varargs no longer leaves a trailing `", "` in the log message.** The
  synthetic per-class helper `$logweaver$va` now takes two arguments — the
  `Arrays.toString(...)` output *and* a leading separator — and drops both when
  the varargs array is empty. `foo(2)` with a `String... args` parameter now
  logs as `Cls.foo(2)`, not `Cls.foo(2, )`.
- Shade no longer warns about the `META-INF/MANIFEST.MF` overlap in
  `log-weaver-agent`: shading now filters both input manifests out, and the
  `ManifestResourceTransformer` writes the final one (with the agent's
  `Premain-Class` / `Agent-Class` entries).
- Shade no longer warns about `module-info.class` in `log-weaver-agent`:
  both `module-info.class` files (agent's own and the shaded-in core's) are
  filtered out, since a `-javaagent:` jar runs on the system class loader as
  an unnamed module regardless.

### Changed
- `README.md` now names the license explicitly (MIT, see `LICENSE`) instead of
  deferring to the parent POM.
- Parent POM declares `<licenses>` (MIT) and `<developers>` explicitly, so the
  effective POM Central sees at deploy time carries them without relying on
  the plumbum parent.

## [0.13] — Interfaces, records and sealed-hierarchy hidden cases

### Added
- `Scopes.sealedPermits` — the set of package-private permitted subtypes of a
  sealed type, collected while the classes directory is scanned. A scoped
  `@LogAll` now uses this to skip those cases.

### Changed
- A `@LogAll` inherited from `package-info` or `module-info` no longer reaches
  three kinds of type:
  1. **interfaces** — methods are abstract, `default` or `static`, and a
     logger field in an interface may only be `public static final` (JVMS 4.5);
  2. **records** — accessors, `equals`, `hashCode`, `toString` and the canonical
     constructor are compiler-generated;
  3. **package-private permitted subtypes of a sealed type** — an
     implementation detail the package deliberately kept to itself.
  A `@LogAll` written *on* the type still applies to it.

### Fixed
- **`ClassFormatError: Illegal field modifiers` when weaving an interface.**
  The synthetic logger field is now `public static final synthetic` inside an
  interface (was `private static final synthetic`, which the verifier rejects).
  Interfaces are also no longer swept up by a scoped `@LogAll`, so the code
  path is defensive only.

## [0.12] — `logReturn` defaults to `true`

### Changed
- `@Log.logReturn` now defaults to `true`. A bare `@Log` therefore emits a
  return log (parameters + boxed return value) rather than an entry log.
  Entry-only logging is still one attribute away: `@Log(logReturn = false)`.

## [0.11]

### Changed
- Small internal cleanups; no user-facing behavior changes.

## [0.10] — BOM

### Added
- `log-weaver-bom` module — a Bill of Materials importing `log-api`,
  `log-weaver-core`, `log-weaver-maven-plugin` and `log-weaver-agent` at one
  managed version. Consumers can then reference any of them without pinning a
  version.

## [0.9] — Bundled `log-api`

### Added
- `log-api` moved under this multi-module build. `@Log` and `@LogAll` now
  release in lockstep with the weaver, which is the only consumer that
  materially cares about their shape.

## [0.8] — Core + agent split

### Added
- `log-weaver-core` — the transformation engine, extracted so the same code
  drives the Maven plugin and the new agent. No build-tool dependencies.
- `log-weaver-agent` — a Java agent that runs the core as a
  `ClassFileTransformer` at class-load time. Shipped as a shaded jar with a
  `Premain-Class` manifest entry, so `-javaagent:log-weaver-agent-<version>.jar`
  is sufficient.
- Varargs support: a method's `String...` (or primitive `...`) parameter is
  logged as comma-separated elements via a per-class helper, not as the
  array's identity hash.

### Changed
- Module renamed from `log-weaver-maven-plugin` to `log-weaver`; the Maven
  plugin is now the `log-weaver-maven-plugin` submodule.

## [0.1–0.7]

Iterative development of the original `log-weaver-maven-plugin` — the initial
`@Log` / `@LogAll` support, the `weave` goal bound to `process-classes`, and
the invokedynamic-based `Supplier<String>` message plumbing for lazy formatting.

Tags for those releases carry the pre-rename artifact name
(`log-weaver-maven-plugin-0.4` through `log-weaver-maven-plugin-0.7`).

[1.2.1]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-1.2.1
[1.2]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-1.2
[1.1]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-1.1
[1.0]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-1.0
[0.13]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-0.13
[0.12]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-0.12
[0.11]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-0.11
[0.10]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-0.10
[0.9]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-0.9
[0.8]: https://github.com/ralfspoeth/log-weaver/releases/tag/log-weaver-0.8
