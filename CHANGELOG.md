# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

<!-- === Copy Template ===
## [Unreleased]

### Added
### Changed
### Deprecated
### Fixed
### Removed
-->

## [Unreleased]

### Added
1. **Explicit Mongo workflow query constraints**<br/>
   Workflow queries can explicitly apply application-provided Mongo pipeline stages before
   projection, limits and pagination, with the same restriction used for page contents and
   total counts. Existing queries and internal workflow loads retain their behavior.
   Unsupported Mongo query constraints fail with `QueryExecutionException`.
1. **Trusted type manifest and registry**<br/>
   Adds a versioned, role-specific type inventory, a context-local immutable registry,
   annotation discovery for standard Spring Boot applications, and a Gradle plugin that
   generates the manifest in consumer JARs.
2. **Read-only Mongo type inventory audit**<br/>
   Adds an explicit raw-BSON audit API that compares persisted FluxFlow type metadata with
   the candidate application's trusted registry without hydrating application objects or
   changing the database. Structured reports distinguish findings, collection failures, and
   incomplete scans. The manifest guide now documents the consumer inventory check and the
   required Expand -> Deploy -> Migrate -> Contract sequence for type changes.
   Audit field lookups and finding paths honor the host's field naming strategy, nested PATH
   mappings and literal dotted KEY names through the same metadata used by guarded reads.
   Legacy type-map application keys such as `typeName` no longer cause false malformed findings;
   nested infrastructure type names remain subject to registry validation.
   Additional type names below current typed-record `types` are now checked against the VALUE
   registry, independently of the JVM mapping entries, matching the guarded read contract.
   Documents exceeding an audit traversal budget now produce a malformed finding with their
   ID and field path, mark the report incomplete, and allow subsequent documents to be inspected.
   Archived step definitions no longer require an active STEP registration for their historical
   kind. Required kind strings and all persisted value type metadata remain validated.
   Audit finding limits now truncate only when an additional finding exists; exactly the configured
   number can complete. Scan counts distinguish unvisited collections from attempted collections.
   Required typed-record containers now report malformed mapped paths without hiding independent
   type-name findings. Present `values` and `types` maps now require matching keys, with findings
   at the mapped missing-entry paths. Non-null JVM-entry containers must be sequences; optional
   step/job legacy fallbacks and missing or null JVM-entry defaults remain supported. Missing
   type discriminators and unrelated registered infrastructure aliases on persisted `TypeRecord`
   maps are reported at the escaped discriminator path. Non-map TypeRecord values and
   `collectionType`, plus non-sequence `componentTypes`, are reported as malformed. Collection
   values whose size differs from `componentTypes`, including nested collection values, are reported
   at the mapped path.
   Used JVM references now require a mapping, and duplicate references are reported even when
   unused. Reference checks preserve matching primitive scalar, BSON `ObjectId` and BSON
   `Document` forms without hydration; Document JSON uses the standard UUID string codec. The
   second reference pass enforces its own depth and node budget after document preflight.
   Guarded-read diagnostics for non-string infrastructure, TypedRecords and step-definition aliases
   use a fixed placeholder instead of invoking their `toString()`; string messages and mapped
   suppressed diagnostics are preserved. This addresses an in-memory diagnostic boundary and makes
   no remote denial-of-service claim.
   [PR #469](https://github.com/lisegmbh/fluxflow/pull/469) @RSchwierzinski
3. **FlowQuery repositories for application-defined Mongo collections**<br/>
   The new `MongoFlowQueryRepositoryFactory` bean creates a `MongoFlowQueryRepository` for any
   application document type. It reads the collection Spring Data maps for that type through the
   application's `MongoTemplate` and supports `withConstraint` with the application's
   `FluxFlowMongoQueryPipelineProvider` beans. See
   [Querying application-defined Mongo collections](docs/features/queries.md#querying-application-defined-mongo-collections).
   [Issue #509](https://github.com/lisegmbh/fluxflow/issues/509)

### Changed
1. **Update Spring Security dependency management for Spring Boot 4**<br/>
   The Spring 4 integration line now manages Spring Security 7.0.9, including the
   fix for CVE-2026-59273. The Spring 3 integration line is unchanged. @RSchwierzinski
1. **Configure FluxFlow's internal Mongo template explicitly**<br/>
   FluxFlow persistence now uses its own guarded `MongoTemplate`. Host-template settings for
   `WriteConcern`, `WriteConcernResolver`, `WriteResultChecking`, `SessionSynchronization` and
   lifecycle events are not automatically copied. Apply these settings through an ordered
   `FluxFlowMongoTemplateCustomizer`; client/database-factory defaults remain in effect.
   See the [Mongo customization migration guidance](docs/features/type-manifest.md#internal-mongo-customization-contract).
2. **Trusted type inventory is validated during application startup**<br/>
   Duplicate discovered step/job kinds, conflicting model/value registrations, malformed
   manifests, and missing manifest classes now stop startup. Registry resolution respects `ClassLoaderProvider`
   and contributor class identity. The manifest plugin requires Gradle 9.2.0+ and Java 17+
   and compiles its Kotlin DSL API at language/API version 2.2. Generation records
   `manifest.covered-packages`; startup skips annotation scans for those packages. Delegate
   IDE builds to Gradle so covered packages pick up type changes. The plugin no longer adds
   byte-exact JAR verification tasks to `check`.
   See the [migration guidance](docs/features/type-manifest.md).
3. **`IsAnyOfOperator` candidates keep the operator's root type**<br/>
   `IsAnyOfOperator.anyOf` is now typed `Set<Expression<TRoot, T>>` instead of
   `Set<Expression<*, T>>`, so the in-memory and Mongo compilers no longer need unchecked casts.
   Expressions built with `isAnyOf(...)` are unaffected; direct constructor or `copy` calls with
   candidates of a different root type must be adjusted.
4. **Reduce Mongo pagination count work**<br/>
   Page queries skip counting when the total follows from a partial page. Required count queries
   omit sorting that cannot affect later stages, including raw provider sorts, while preserving
   filters and sorts before limits, skips or unknown pipeline stages. Composite provider
   operations remain intact in counts, including their permission filters. @tk-lise

### Deprecated
1. **Two-argument scheduled-job reconciliation APIs**<br/>
   The constructor and `BasicConfiguration` factory remain source- and JVM-signature compatible,
   but retain bulk, fail-fast reads. Use the four-argument APIs for per-job isolation with raw
   references; migrate old configuration overrides to the four-argument bean factory.

### Fixed
1. **Fail-closed persisted step and job activation**<br/>
   Persisted step and job kinds are now resolved only through exact, role-specific trusted
   registrations. Unknown kinds fail before their classes can be initialized or constructed.
   Existing fully qualified kinds remain supported when present in the generated manifest or an
   explicit context-local registration.
   Technical step construction and definition-building failures remain visible when general
   exception restoration is disabled, while unknown kinds and incompatible versions retain
   the persisted-definition fallback. Technical failures keep the `StepActivationException`
   contract and their original cause. [PR #469](https://github.com/lisegmbh/fluxflow/pull/469) @RSchwierzinski
   Job definition-building failures, including linkage errors after construction, now retain
   the `JobActivationException` contract and original cause, allowing reconciliation to
   continue with healthy jobs. Existing activation failures are not wrapped again.
   [PR #469](https://github.com/lisegmbh/fluxflow/pull/469) @RSchwierzinski
2. **Fail-closed Mongo type materialization**<br/>
   FluxFlow Mongo reads now validate model and value type metadata synchronously against the
   context-local trusted type registry before Spring Data resolves a class. Repository, FlowQuery,
   aggregation, projection and bootstrap reads share the guarded converter in both Spring Boot
   compatibility lines. Scheduled-job startup reconciliation reads identifiers first and isolates
   a rejected job so healthy neighboring jobs can still be restored.
3. **Mongo mapping and logical type alias consistency**<br/>
   Guarded reads, type-record bootstrap migration and scheduled-job reference queries honor
   host field naming and status conversion, including nested PATH mappings and literal dotted
   KEY names. `isType` finds registered MODEL and VALUE aliases,
   including subtype filters and custom type keys. Dual-role projections accept their declared
   root aliases while nested values and complete workflow models retain strict role checks.
4. **Fail-closed Mongo value reconstruction**<br/>
   Legacy value type maps and current typed records now resolve custom value types through the
   context-local trusted registry. Persisted type names no longer reach a class loader, malformed
   type graphs fail with defined errors, and unknown values are rejected before create, save, or
   legacy migration writes data. Registrations authorize exact persisted keys, container conversion
   is limited to fixed built-ins, and enum values in structurally untyped maps are rejected before
   their type information can be lost.

5. **Exact Mongo built-in scalar restoration**<br/>
   Restores BSON-normalized Byte, Short, Float, BigDecimal, BigInteger and URL values only for
   their fixed registered types, preserving numeric ranges, reversible Float values and decimal
   precision. Production JavaTime reconstruction follows the isolated host converter's JSR-310
   or native UTC behavior. Big-number writes still require the host's chosen representation;
   standalone converters keep their existing constructor signatures and have no host timezone
   bridge. Type-record migration validates newly constructed records before buffering writes,
   leaving rejected documents unchanged under its configured Fail or Warn policy.
6. **Safe Mongo collection reconstruction**<br/>
   Rejects URL values in sets before hashing can resolve their hosts, including URLs in nested
   collections and map keys or values. Preserves registered collection instances when validated
   elements need no reconstruction. Read-only JVM reference indexes avoid repeated mapping scans
   and reject duplicate references. [PR #468](https://github.com/lisegmbh/fluxflow/pull/468)
7. **Exact enum and text scalar reconstruction**<br/>
   Preserves case-sensitive enum constants and restores Duration, Period, zone, URI and Locale
   string representations. Locale values that would lose fields during writing are rejected before
   persistence, including in nested maps. Historical three-argument Spring step-persistence bean
   overrides remain effective, and Mongo policy validation uses the same exact value resolver as
   reconstruction.
8. **Reject unsupported automatic Mongo value types before writing**<br/>
   Year, YearMonth, OffsetDateTime, OffsetTime, ZonedDateTime and Kotlin Unit require an explicit
   VALUE registration and matching host codec/conversion support. They are no longer automatically
   admitted as built-ins. The fixed BSON Document alias safely reconstructs maps while application
   aliases and subclasses retain their strict instance requirements.
9. **Mongo FlowQuery `findFirst`/`findSingle` respect pagination**<br/>
   The internal result limit of `findFirst`, `findFirstOrNull`, `findSingle` and `findSingleOrNull`
   is now applied after the requested page is selected. Pages after the first one return their
   elements instead of `null` or a `QueryExecutionException`. Limits set by the caller are kept,
   and these lookups no longer run a count query.
   [PR #484](https://github.com/lisegmbh/fluxflow/pull/484) @bobmazy
10. **In-memory `isAnyOf` evaluates its candidates**<br/>
   The in-memory FlowQuery backend now compiles and evaluates `isAnyOf` candidates instead of
   comparing values against unevaluated expressions, so contained values match and negated `IN`
   filters invert correctly. Global step and job queries on in-memory persistence resolve their
   workflows again instead of failing with `WorkflowNotFoundException`/`NoSuchElementException`.
   [PR #489](https://github.com/lisegmbh/fluxflow/pull/489) @bobmazy
11. **Mongo CI test image security fixes**<br/>
   Updates all Mongo test fixtures to `mongo:8.0.38` for patched Brotli libraries
   and removal of the G3/AAA trust anchors affected by the eMudhra incident. @RSchwierzinski
12. **Restore ISO calendar dates from Mongo value records**<br/>
   Typed step data, step metadata and job parameters now restore ISO date strings as
   `LocalDate` in current records and legacy type maps. Existing BSON dates remain readable.
   @tk-lise
13. **FlowQuery sorting honors the Mongo field mapping**<br/>
   Sort keys are now resolved through the mapping of the executing `MongoTemplate`, like filters
   already were. Sorting on a property renamed by a `FieldNamingStrategy` or on an `@Id` property
   that is not named `id` no longer falls back silently to `_id` order. Paged queries no longer
   fail to read their total count when a `FieldNamingStrategy` is configured.
14. **`isType` on application-defined Mongo collections fails instead of silently matching nothing**<br/>
   On repositories created by `MongoFlowQueryRepositoryFactory`, an `isType` filter that no
   registered concrete type can satisfy now fails with a `QueryExecutionException` naming the
   type. It previously compiled to a match that could never succeed, or always succeeded when
   negated. Register the concrete subtypes as `value` entries to query them; a type stored under
   a Spring Data `@TypeAlias` needs that alias as its registered key. FluxFlow's own queries are
   unchanged. See [isType](docs/features/queries.md#istype).
   [Issue #512](https://github.com/lisegmbh/fluxflow/issues/512)

### Removed

## [0.3.0] - 2026-10-06

### Added
1. **FlowQuery API**<br/>
   Introduces an expression-based querying approach that offers a more expressive and unified API.
   [Issue #140](https://github.com/lisegmbh/fluxflow/issues/140)
2. **Reusable step data imports (`@Import`)**<br/>
   Enables reusing and composing common step data sets by importing data definitions from another type.
   Supports optional kind prefixing (CamelCase or Plain) 
   and merges data listeners from the imported and parent step, 
   reducing duplication and improving maintainability.
   [Issue #145](https://github.com/lisegmbh/fluxflow/issues/145)
3. **Shared security baseline tests**<br/>
   Adds a mandatory test gate and shared characterization fixtures for both Spring
   compatibility lines. This test infrastructure does not change production type resolution.
4. **Docker runtime for Jenkins integration tests**<br/>
   Provides a per-agent Docker sidecar through a shared Unix socket, checks readiness from
   the Gradle container, and retains test reports on build failures. Security-test exceptions
   include their full causes in the build log. The Kubernetes cluster must permit the
   privileged Docker sidecar.

### Changed
1. **Spring integration artifacts are now published in two explicit lines**<br/>
   All Spring Boot integration artifacts are now published under coordinates that carry the supported
   Spring Boot major version: `*-spring3` for Spring Boot 3 (e.g. `de.lise.fluxflow:springboot-spring3`)
   and `*-spring4` for Spring Boot 4 (e.g. `de.lise.fluxflow:springboot-spring4`).
   The historical, unsuffixed coordinates (e.g. `de.lise.fluxflow:springboot`) are legacy Boot 3-only
   releases and will not receive new versions - migrate to the `-spring3` coordinates when upgrading.
   Core artifacts remain Spring-agnostic and keep their unsuffixed coordinates.
   Both lines are released together, and the build now verifies the published coordinates
   before anything is published.
   [Issue #401](https://github.com/lisegmbh/fluxflow/issues/401),
   [Issue #402](https://github.com/lisegmbh/fluxflow/issues/402),
   [Issue #405](https://github.com/lisegmbh/fluxflow/issues/405)
2. **Spring Boot 4 variants now use Jackson 3**<br/>
   The `-spring4` variant of `springboot-web` now consumes Spring Boot 4's auto-configured
   Jackson 3 `ObjectMapper` (`tools.jackson.databind.ObjectMapper`) instead of requiring a
   Jackson 2 `com.fasterxml.jackson.databind.ObjectMapper` bean, which Spring Boot 4 no longer auto-configures.
   This fixes context startup failures (`NoSuchBeanDefinitionException: com.fasterxml.jackson.databind.ObjectMapper`)
   and removes the need for the deprecated `spring-boot-jackson2` workaround in consuming
   applications. 
   `tools.jackson.module:jackson-module-kotlin` is now a runtime dependency of
   `springboot-web-spring4`, so request bodies deserialize into Kotlin data classes out of the box.
   The `-spring3` variants are unaffected and remain on Jackson 2.

### Deprecated
1. **Legacy Query/Filter API**<br/>
   The legacy query and filter APIs are now deprecated in favor of the new FlowQuery API.   
   [Issue #140](https://github.com/lisegmbh/fluxflow/issues/140)

### Fixed
### Removed

## [0.2.0] - 2025-10-02
### Added
1. **Optional sort property**<br/>
   Enhanced Sort Functionality to Handle Nullable Properties. The Sort interface now includes a nullableProperty function that allows nullable properties to be used for sorting. [Issue #135](https://github.com/lisegmbh/fluxflow/issues/135)
2. **Inclusion of nested/recursive validation constraints**<br/>
   The Jakarta validation now reports validation constraints
   present on step data property's type, as long as the property is itself annotated with `@Valid`. [Issue #152](https://github.com/lisegmbh/fluxflow/issues/152)
3. **Versioning information for step definitions**<br />
   Step definitions and steps can now carry versioning information.
   They can be applied by annotating a step with the new `@Version` annotation.
4. **Compatibility checks and restored versions for steps**<br />
   FluxFlow can now check if the current step definition is still compatible with the version that has been used to
   originally create a step to be loaded from persistence.
   If it is incompatible, a restored/historic version of the affected step can be returned.
   See [https://docs.fluxflow.cloud/see/2](https://docs.fluxflow.cloud/see/2) for more information.
5. **Allow passing additional information when updating step data**<br />
   The `StepDataService` now accepts an additional parameter allowing developers to pass additional context information.
6. **DoesNotContainElement filter**
   The filter 'DoesNotContainElement' has been added, which matches collections not matching a given element.
7. **Not filter**<br />
   The `Not` filter has been added, which negates the result of the inner filter.
8. **Job querying feature**<br/>
   Added the ability to query for jobs using the `JobService.findAll` method. This allows developers to retrieve jobs based on various criteria.
9. **ElemMatch filter**<br />
   The `ElemMatch` filter has been added, which matches collections where the inner filter matches any element of the collection.
10. **Job duplication**
    The `duplicateJob` method has been added, which duplicates the given job and schedules it for a workflow.
11. **Workflow definition metadata**<br/>
    Similar to steps, jobs, and step data, workflow definitions now support metadata. The metadata is automatically extracted from
    annotations present on the workflow model class. This metadata can be accessed via the `WorkflowDefinition.metadata` property.
    [Issue #86](https://github.com/lisegmbh/fluxflow/issues/86) and [Issue #50](https://github.com/lisegmbh/fluxflow/issues/50)
12. **Scheduled job reconciliation on startup**<br/>
    Added a startup `BootstrapAction` that validates all jobs marked as `Scheduled` in persistence and automatically reschedules any that are missing from the active scheduler implementation. Enable with `fluxflow.scheduling.reconcileOnStartup=true`.
13. **Possibility to intercept job executions**<br/>
    Developers can now register JobExecutionInterceptors allowing them to intercept immediate job executions.
    This allows for custom setup and teardown actions,
    which might be necessary as jobs are regularly executed outside a request context.
    [Issue #337](https://github.com/lisegmbh/fluxflow/issues/337)

### Changed
1. **Configurable replacement scope for workflow continuations**<br/>
   The `Continuation.workflow` function now supports a `replacementScope` parameter that defines which workflow elements should be replaced.
   The default value is an empty scope, which means that only the workflow itself is replaced. 

   Previously, the standard behavior of a workflow replacement continuation was to replace the steps and jobs of the workflow. [Issue #99](https://github.com/lisegmbh/fluxflow/issues/99)
2. Added an optional `version` property to MongoDB's StepDocument.
   There is no need for a migration, as the field is optional/nullable.
3. A custom collation can now be specified when ensuring indexes using `MongoBootstrapAction`.
4. MongoDB documents now use a different data structure to store map entries and their data types. See [https://docs.fluxflow.cloud/see/1](https://docs.fluxflow.cloud/see/1) for more information.
5. If a FluxFlow job has no explicit cancellation key,  
   Quartz now uses the workflow and job identifier as the job key.  
   This enables more efficient lookups for pre-scheduled jobs.  
   To fall back to lookups based on the job detail map (which requires iterating over all scheduled jobs),  
   set `fluxflow.quartz.legacyLookup` to `true`.

### Fixed
1. **NPE within ParamMatcher.isAssignable**<br/>
   The `NullPointerException` that has been thrown within
   `ParamMatcher.isAssignable` when passing in a generic type has been fixed.
   [Issue #158](https://github.com/lisegmbh/fluxflow/issues/158)
2. **SOE with AndFilter in InMemoryFilter**<br/>
   Fixed a bug in the `InMemoryFilter` implementation where the `and` filter was not implemented correctly and caused a stack overflow error with infinite recursion of `and` calls.
3. **NPE with NullablePropertyFilter in InMemoryFilter**<br/>
   Fixed a bug in the `InMemoryFilter` implementation where the `nullableProperty` filter was incorrectly casting nullable properties
   and not properly handling null values, which caused `NullPointerException`s during filtering.
4. **CNFE for singleton lists and sets**
   Fixed a bug in `assertType` in `SimpleType.kt` where lists and sets with one element cause a `ClassNotFoundException` because they are stored using the internal singleton collection types.

### Removed
1. Removed the unused `Type.toKClass()` extension function from `de.lise.fluxflow.reflection`.

## [0.1.0] - 2024-03-10
### Added
1. **Model listeners**<br/>
A model listener can be used to act upon changes to a workflow's model.
Similar to data listeners,
model listeners are declared by creating a function within the workflow model and annotating it with `@ModelListener`.
[Issue #70](https://github.com/lisegmbh/fluxflow/issues/70)
2. **Job(definition) metadata**<br/>
Jobs and job definitions now support adding metadata using annotations.
3. **Step data modification policy**<br />
A step data modification policy can be used to control the modification behaviour on inactive steps. The policy can be accessed by the step data definition.
[Issue #90](https://github.com/lisegmbh/fluxflow/issues/90)
4. **Step data metadata**<br />
Step data can now also be annotated with metadata.
   The metadata can be accessed via the step data definition. [Issue #50](https://github.com/lisegmbh/fluxflow/issues/50)

### Changed
1. Harmonized Spring Boot dependencies.
2. The Spring packages are now targeting version 3.2.1.
3. `AnyOfFilter`, `InMemoryAnyOfFilter` and `MongoAnyOfFilter` have been renamed to `[...]InFilter` and deprecated aliases have been added to maintain API compatibility. The `Filter` interface now also exposes a `Filter.in` function.
4. The `Filter.in` and `Filer.anyOf` are now accepting a more general `Collection<TModel>` parameter. Additionally, there is an overload that directly accepts the more sensible `Set<TModel>`. [Issue #101](https://github.com/lisegmbh/fluxflow/issues/101)
5. Packages depending on or extending Spring Boot functionalities are now consistently prefixed with `springboot-`. [Issue #38](https://github.com/lisegmbh/fluxflow/issues/38) 
6. The `WorkflowService` is now a composition of all CRUD-related services. [Issue #109](https://github.com/lisegmbh/fluxflow/issues/109)
   - create: `WorkflowStarterService`
   - read: `WorkflowQueryService`
   - update: `WorkflowUpdateService`
   - delete: `WorkflowRemovalService` 

### Deprecated
1. `Workflow.id` has been renamed to `Workflow.identifier`. The `id` property remains as an alias and is deprecated.
2. `AnyOfFilter`, `InMemoryAnyOfFilter` and `MongoAnyOfFilter` are now deprecated aliases for `InFilter`, `InMemoryInFilter` and `MongoInFilter`.

### Fixed
1. Changes to the step and workflow are now persisted before publishing events. [Issue #47](https://github.com/lisegmbh/fluxflow/issues/47)
2. Persisting and publishing of step and workflow updates are now skipped if the element didn't actually change. Can be disabled by setting `fluxflow.change-detection.step` or `fluxflow.change-detection.workflow` to `false`. [Issue #49](https://github.com/lisegmbh/fluxflow/issues/49)
3. Dependency injection now throws an exception if the dependency resolution fails for other reasons than a missing dependency (e.g. duplicate beans). [Issue #110](https://github.com/lisegmbh/fluxflow/issues/110)
4. Steps with custom step kinds can now be activated successfully. [Issue #115](https://github.com/lisegmbh/fluxflow/issues/115)

### Removed
1. Removed experimental and broken `de.lise.fluxflow:memorycache` module. [Issue #94](https://github.com/lisegmbh/fluxflow/issues/94)
2. The `WorkflowService.replace` function has been removed as it leaked internal functionality. [Issue #10](https://github.com/lisegmbh/fluxflow/issues/10)

## [0.0.1] - 2024-01-24

### Added
1. Initial FluxFlow release
