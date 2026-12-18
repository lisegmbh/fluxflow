# Query System

FluxFlow provides a powerful type-safe query API through the `de.fluxflow.flowquery` package.
This system allows you to build complex queries with filtering conditions,
sorting rules,
and pagination settings.

!!! warning "Deprecation Notice"
    The old query API (`JobQuery`, `ContinuationRecordQuery`, etc.) is deprecated
    and will be removed in a future release.
    Please migrate to the new FlowQuery API described below.

## Overview

The FlowQuery API combines three main components:

- **Type-safe filtering expressions** - Build compile-time checked filter conditions
  using [expression operators](#expression-operators)
- **Sorting rules** - Define result ordering using multiple criteria
- **Pagination settings** - Control result set size and paging

## Building Queries

### Filtering

Filtering allows you to limit result sets based on type-safe conditions.
Each queryable domain object exposes its filterable properties through a corresponding `*Queryable` interface.

See the [Expression Operators](#expression-operators) section for a complete list of available filtering operations.

**Example using WorkflowQueryable:**

```kotlin
data class PizzaOrder(val city: String)

// Create a query filtering workflows by city
val query = FlowQuery.of<WorkflowQueryable>()
    .where {
        get(WorkflowQueryable::model)
            .get(PizzaOrder::city)
            .isEqual("Cologne")
    }
```

The FlowQuery API provides various filtering operations,
grouped into the following categories:

### Conditional Filtering

When filters depend on optional input values,
you can use `ifPresent` to conditionally append a predicate.

A value is considered absent when it is:
- `null`
- a blank `CharSequence`
- an empty `Collection`
- an empty `Map`
- an empty `Array`

```kotlin
data class WorkflowSearchRequest(
    val city: String?,
    val statuses: List<String>?,
)

val query = FlowQuery.of<WorkflowQueryable>()
    .ifPresent(request.city) { city ->
        get(WorkflowQueryable::model)
            .get(PizzaOrder::city)
            .isEqual(city)
    }
    .ifPresent(request.statuses) { statuses ->
        get(WorkflowQueryable::status)
            .isAnyOf(statuses)
    }
```

This keeps query building fluent and avoids manual `if` branches around each optional filter.

| Category                            | Operations                                                   |
|-------------------------------------|--------------------------------------------------------------|
| [Logical](#logical-operators)       | `allTrue`, `anyTrue`, `and`, `or`, `not`                     |
| [Comparison](#comparison-operators) | `isEqual`, `isNotEqual`, `isGreaterThan`, `isLessThan`, etc. |
| [String](#string-operators)         | `startsWith`, `endsWith`, `contains`                         |
| [Collection](#collection-operators) | `contains`, `containsElementThat`                            |

### Sorting

Sorting defines the order of results.
You can combine multiple sorting criteria that are applied in sequence.

```kotlin
data class PizzaOrder(val city: String, val invoicedAmount: Double)

// Sort workflows by city (ascending) then by invoiced amount (descending)
val query = FlowQuery.of<WorkflowQueryable>()
    .sort {
        Sorting.asc(get(WorkflowQueryable::model).get(PizzaOrder::city))
    }
    .sort {
        Sorting.desc(get(WorkflowQueryable::model).get(PizzaOrder::invoicedAmount))
    }
```

### Pagination

To retrieve paginated results,
use the `paged` method on your query:

```kotlin
data class PizzaOrder(val city: String)

// Get the first page with 50 items per page
val query = FlowQuery.of<WorkflowQueryable>()
    .paged(pageIndex = 0, pageSize = 50)

// Or use a PaginationRequest object
val query = FlowQuery.of<WorkflowQueryable>()
    .paged(PaginationRequest(pageIndex = 0, pageSize = 50))
```

!!! tip "Best Practice"
    Always define a sort order when using pagination to ensure reproducible results.
    See the [Sorting](#sorting) section for details.

## Advanced Usage

### Combining Operations

FlowQuery operations can be chained to create complex queries.
All operations are immutable - each one returns a new FlowQuery instance.

The following example combines [filtering](#filtering),
[sorting](#sorting),
and [pagination](#pagination):

```kotlin
data class PizzaOrder(val city: String, val invoicedAmount: Double)

val query = FlowQuery.of<WorkflowQueryable>()
    .where {
        get(WorkflowQueryable::model)
            .get(PizzaOrder::city)
            .isEqual("Cologne")
    }
    .sort {
        Sorting.asc(get(WorkflowQueryable::model).get(PizzaOrder::invoicedAmount))
    }
    .paged(pageIndex = 0, pageSize = 20)
```

## Expression Operators

FluxFlow provides a comprehensive set of expression operators for building type-safe queries. These operators are
available
either directly on expressions or through extension functions.

### Operator Overview

| Category       | Operator               | Description                           | Source    | Import Required                                        |
|----------------|------------------------|---------------------------------------|-----------|--------------------------------------------------------|
| **Logical**    | [`allTrue`](#alltrue)              | Combines multiple predicates with AND | Direct    | No                                                     |
|                | [`anyTrue`](#anytrue)              | Combines multiple predicates with OR  | Direct    | No                                                     |
|                | [`and`](#and-extension)                  | Combines two predicates with AND      | Extension | `ExpressionExtensions.Logical.and`                     |
|                | [`or`](#or-extension)                   | Combines two predicates with OR       | Extension | `ExpressionExtensions.Logical.or`                      |
|                | [`not`](#not-extension)                  | Negates a predicate                   | Extension | `ExpressionExtensions.Logical.not`                     |
| **Comparison** | [`isEqual`](#isequal)              | Tests equality                        | Direct    | No                                                     |
|                | [`isNotEqual`](#isnotequal)           | Tests inequality                      | Direct    | No                                                     |
|                | [`isLessThan`](#islessthan)           | Less than comparison                  | Direct    | No                                                     |
|                | [`isLessThanOrEqual`](#islessthanorequal)    | Less than or equal comparison         | Direct    | No                                                     |
|                | [`isGreaterThan`](#isgreaterthan)        | Greater than comparison               | Direct    | No                                                     |
|                | [`isGreaterThanOrEqual`](#isgreaterthanorequal) | Greater than or equal comparison      | Direct    | No                                                     |
|                | [`isAnyOf`](#isanyof)              | Tests if value matches any in a set   | Direct    | No                                                     |
| **String**     | [`startsWith`](#startswith)           | Tests string prefix                   | Extension | `ExpressionExtensions.Strings.startsWith`              |
|                | [`endsWith`](#endswith)             | Tests string suffix                   | Extension | `ExpressionExtensions.Strings.endsWith`                |
|                | [`contains`](#contains-string)             | Tests substring presence              | Extension | `ExpressionExtensions.Strings.contains`                |
| **Collection** | [`contains`](#contains-collection)             | Tests element presence                | Extension | `ExpressionExtensions.Collections.contains`            |
|                | [`containsElementThat`](#containselementthat)  | Tests for matching element            | Extension | `ExpressionExtensions.Collections.containsElementThat` |
| **Type**       | [`isType`](#istype)               | Tests type of value                   | Extension | `ExpressionExtensions.Types.isType`                    |
|                | [`asType`](#astype)               | Casts value to type                   | Extension | `ExpressionExtensions.Types.asType`                    |
| **Property**   | [`get`](#get-direct)                  | Accesses property value               | Direct    | No                                                     |
| **Map**        | [`get`](#get-extension)                  | Accesses map value by key             | Extension | `ExpressionExtensions.Maps.get`                        |

### Logical Operators

#### allTrue

| **Overview**    | Creates a predicate that combines multiple boolean expressions with AND |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `allTrue` operator creates a predicate that combines multiple boolean expressions with logical AND. All provided predicates must evaluate to true for the result to be true.

**Usage:**

```kotlin
query.where { root ->
    root.allTrue(
        { get(User::active).isEqual(true) },
        { get(User::age).isGreaterThan(18) }
    )
}
```

#### and (Extension)

| **Overview**    | Combines two predicates with AND using infix notation                  |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Logical.and` |
| **Availability**| Extension function                                                    |

The `and` operator combines two predicates with logical AND using infix notation, improving readability for simple conjunctions.

**Usage:**

```kotlin
query.where { root ->
    get(User::active).isEqual(true) and
            get(User::age).isGreaterThan(18)
}
```

#### anyTrue

| **Overview**    | Creates a predicate that combines multiple boolean expressions with OR |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `anyTrue` operator creates a predicate that combines multiple boolean expressions with logical OR. The result is true if any predicate evaluates to true.

**Usage:**

```kotlin
query.where { root ->
    root.anyTrue(
        { get(User::role).isEqual("admin") },
        { get(User::role).isEqual("manager") }
    )
}
```

#### or (Extension)

| **Overview**    | Combines two predicates with OR using infix notation                   |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Logical.or` |
| **Availability**| Extension function                                                    |

The `or` operator combines two predicates with logical OR using infix notation, improving readability for simple disjunctions.

**Usage:**

```kotlin
query.where { root ->
    get(User::role).isEqual("admin") or
            get(User::role).isEqual("manager")
}
```

#### not (Extension)

| **Overview**    | Negates a predicate expression                                         |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Logical.not` |
| **Availability**| Extension function                                                    |

The `not` operator negates a predicate expression, inverting its boolean result.

**Usage:**

```kotlin
query.where { root ->
    get(User::active).isEqual(false).not()
}
```

### Comparison Operators

#### isEqual

| **Overview**    | Tests if two values are equal                                          |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `isEqual` operator performs an equality comparison between values. It supports comparing against constant values or other expressions, using the standard Kotlin equality check internally.

**Usage with constant:**

```kotlin
query.where { root ->
    get(User::name).isEqual("John")
}
```

**Usage with expression:**

```kotlin
query.where { root ->
    // Compare with another property
    get(User::age).isEqual(
        get(User::minimumAge)
    )
}
```


#### isNotEqual

| **Overview**    | Tests if two values are not equal                                      |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `isNotEqual` operator compares values for inequality. It can compare against constant values or other expressions, using the standard Kotlin equality check internally.

**Usage with constant:**

```kotlin
query.where { root ->
    get(User::status).isNotEqual("inactive")
}
```

**Usage with expression:**

```kotlin
query.where { root ->
    // Compare with another property
    get(User::currentRole).isNotEqual(
        get(User::previousRole)
    )
}
```


#### isLessThan

| **Overview**    | Tests if one value is less than another                                |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `isLessThan` operator tests if one value is less than another.

**Usage:**

```kotlin
query.where { root ->
    get(User::age).isLessThan(18)
}
```

#### isLessThanOrEqual

| **Overview**    | Tests if one value is less than or equal to another                    |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `isLessThanOrEqual` operator tests if one value is less than or equal to another.

**Usage:**

```kotlin
query.where { root ->
    get(Order::amount).isLessThanOrEqual(1000.0)
}
```

#### isGreaterThan

| **Overview**    | Tests if one value is greater than another                             |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `isGreaterThan` operator tests if one value is greater than another.

**Usage:**

```kotlin
query.where { root ->
    get(User::age).isGreaterThan(18)
}
```

#### isGreaterThanOrEqual

| **Overview**    | Tests if one value is greater than or equal to another                 |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `isGreaterThanOrEqual` operator tests if one value is greater than or equal to another.

**Usage:**

```kotlin
query.where { root ->
    get(Order::amount).isGreaterThanOrEqual(100.0)
}
```

#### isAnyOf

| **Overview**    | Tests if a value matches any value in a given set                      |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                          |
| **Availability**| Direct method                                                          |

The `isAnyOf` operator tests if a value matches any value in a given set or collection.

**Usage:**

```kotlin
query.where { root ->
    get(User::status).isAnyOf("ACTIVE", "PENDING")
    // Or with a collection:
    get(User::status).isAnyOf(listOf("ACTIVE", "PENDING"))
}
```

### String Operators

#### startsWith

| **Overview**    | Tests if a string starts with a given prefix                           |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Strings.startsWith` |
| **Availability**| Extension function                                                    |

The `startsWith` operator tests if a string starts with a given prefix. You can also specify case sensitivity.

**Usage:**

```kotlin
query.where { root ->
    get(User::email).startsWith("admin@")
    // With case sensitivity:
    get(User::email).startsWith("ADMIN@", ignoreCasing = false)
}
```

#### endsWith

| **Overview**    | Tests if a string ends with a given suffix                            |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Strings.endsWith` |
| **Availability**| Extension function                                                    |

The `endsWith` operator tests if a string ends with a given suffix.

**Usage:**

```kotlin
query.where { root ->
    get(User::email).endsWith("@company.com")
}
```

#### contains (String)

| **Overview**    | Tests if a string contains a given substring                          |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Strings.contains` |
| **Availability**| Extension function                                                    |

The `contains` operator tests if a string contains a given substring. You can also specify case sensitivity.

**Usage:**

```kotlin
query.where { root ->
    get(User::name).contains("John")
    // Case-sensitive search:
    get(User::name).contains("JOHN", ignoreCasing = false)
}
```

### Collection Operators

#### contains (Collection)

| **Overview**    | Tests if a collection contains a specific element                     |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Collections.contains` |
| **Availability**| Extension function                                                    |

The `contains` operator tests if a collection contains a specific element, or the value of another expression.

**Usage:**

```kotlin
query.where { root ->
    get(User::roles).contains("ADMIN")
    // Or with an expression:
    get(User::roles).contains(other.get(Role::name))
}
```

#### containsElementThat

| **Overview**    | Tests if a collection contains any element matching a predicate        |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Collections.containsElementThat` |
| **Availability**| Extension function                                                    |

The `containsElementThat` operator tests if a collection contains any element matching a predicate.

**Usage:**

```kotlin
query.where { root ->
    get(User::orders).containsElementThat {
        get(Order::amount).isGreaterThan(1000.0)
    }
}
```

### Type Operators

#### isType

| **Overview**    | Tests if a value is of a specific type or any of its subtypes         |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Types.isType` |
| **Availability**| Extension function                                                    |

For MongoDB repositories, the type check uses the application's configured Mongo type metadata
field. The check includes the specified concrete type and its non-abstract subtypes declared as
`model` or `value` entries in the [trusted type registry](type-manifest.md).
If no registered type is assignable to the requested type, the check matches no document.
On [application-defined collections](#querying-application-defined-mongo-collections)
the query fails instead, with a `QueryExecutionException` that names the type.

**Usage:**

```kotlin
query.where { root ->
    get(User::address).isType(ShippingAddress::class)
}
```

!!! note "MongoDB Implementation"
    - Translates to a MongoDB `$in` query on the configured type metadata field
    - Includes registered non-abstract subtypes
    - Uses the context-local immutable type registry

!!! warning "Common Pitfalls"
    - Undeclared model or value types are intentionally excluded:
      their documents are not found
    - Interfaces and abstract classes contribute nothing; register each concrete subtype
    - Relies on the configured Mongo type metadata field being present
    - Class name or package changes affect existing queries

**Example with inheritance:**

```kotlin
// Define a class hierarchy
abstract class Address
class ShippingAddress : Address()
class BillingAddress : Address()

// Register every concrete subtype that queries should find.
// Registering only the abstract Address would match nothing.
@Bean
fun addressTypes() = TypeRegistrationContributor {
    listOf(
        TypeRegistration(TypeRole.VALUE, ShippingAddress::class.java.name, ShippingAddress::class),
        TypeRegistration(TypeRole.VALUE, BillingAddress::class.java.name, BillingAddress::class),
    )
}

// Matches ShippingAddress and any registered non-abstract subclass of it
query.where { root ->
    get(User::address).isType(ShippingAddress::class)
}

// Matches both registered subtypes
query.where { root ->
    get(User::address).isType(Address::class)
}
```

The [trusted type manifest](type-manifest.md) page describes the registration options,
including the Gradle plugin as an alternative to the contributor bean.

#### asType

| **Overview**    | Casts a value to a more specific type                                 |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Types.asType` |
| **Availability**| Extension function                                                    |

The `asType` operator casts a value to a more specific type for further property access or filtering.

**Usage:**

```kotlin
query.where { root ->
    get(User::address).asType(ShippingAddress::class)
        .get(ShippingAddress::country).isEqual("DE")
}
```

### Property Access

#### get (Direct)

| **Overview**    | Accesses a property value of an object                                |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | None required (direct method)                                         |
| **Availability**| Direct method                                                         |

The operator provides type-safe access to properties of the current expression's value type. It works with any Kotlin property that can be represented by `KProperty1`. The returned expression preserves type information for further operations.

**Usage with single property:**

```kotlin
query.where { root ->
    get(User::name).isEqual("John")
}
```

**Usage with chained properties:**

```kotlin
query.where { root ->
    get(User::address).get(Address::city).isEqual("Berlin")
}
```


### Map Operations

#### get (Extension)

| **Overview**    | Accesses a value in a map by key                                      |
|-----------------|-----------------------------------------------------------------------|
| **Import**      | `import de.fluxflow.flowquery.expression.ExpressionExtensions.Maps.get` |
| **Availability**| Extension function                                                    |

The `get` operator for maps accesses a value in a map by key, either as a constant or from another expression.

**Usage:**

```kotlin
query.where { root ->
    get(User::attributes).get(const("role")).isEqual("admin")
    // Or with a dynamic key:
    get(User::attributes).get(other.get(Setting::key)).isEqual("value")
}
```


## Mongo workflow query pipeline extensions

Applications can pass an immutable `QueryConstraint` explicitly with a workflow FlowQuery:

```kotlin
workflowService.findAll(Model::class, query, constraint)
```

The service and persistence forward the same constraint separately from query mapping.
The Mongo adapter uses `MongoFlowQueryRepository.withConstraint(constraint)`, an immutable
repository view that also supports projection and first/single queries. It consults ordered
`FluxFlowMongoQueryPipelineProvider` beans with the persisted root type and constraint.
Providers return `null` when unsupported, or a list of read-only stages when accepted;
an empty list explicitly accepts an unrestricted operation. No accepting provider is an error.

Stages preserve the raw root document shape and precede projection, limits, counting and
pagination. Each execution resolves them once for both page contents and total counts.
Provider failures and guarded document-conversion failures propagate.

Provider beans are resolved lazily during constrained execution, not while constructing
workflow persistence. Each execution keeps Spring ordering and resolves the provider list
once, so request-scoped providers and providers depending on the workflow service can be used.

Existing overloads without a constraint retain their behavior and do not consult providers.
This includes `findAll(query)`, `getAll()`, `getAll(query)`, `getAll(type)` and
`getAll(type, query)`, as well as direct workflow ID reads. Step and job searches use
these ordinary calls when loading their workflows; a separately constrained workflow query
does not restrict those internal loads. Applications authorize the legacy methods, ID reads,
and step, job and continuation operations independently.
Explicit constraints are currently supported only by `WorkflowMongoPersistence`.
`WorkflowTestPersistence` and the Spring Boot 3/4 in-memory configurations that use it
throw `UnsupportedOperationException` for `findAll(query, constraint)`. Their ordinary
query methods remain available. Test the restricted execution path with Mongo, or mock
the relevant service boundary when testing controller behavior without a database.
A Mongo-specific permission filter cannot be evaluated by the in-memory adapter.
Missing or non-accepting Mongo providers cause `QueryExecutionException` before any
query is sent to MongoDB. Exceptions raised by a provider itself continue to propagate.

Existing persistence implementations remain compatible and reject the new overload until
they explicitly support it. FluxFlow has no Spring Tools dependency or permission policy.
Applications enforce mandatory authorization through a protected reader/service API whose
filter argument has no default; the legacy FluxFlow overload is not an authorization boundary.
No thread-local scope or consumption check is needed. Early returns without database calls
are valid, and constraints can be passed explicitly across threads.

## Querying application-defined Mongo collections

FlowQuery is not limited to FluxFlow's own documents.
With Mongo persistence enabled,
FluxFlow registers a `MongoFlowQueryRepositoryFactory` bean
that creates a FlowQuery repository for any document type of your application:

```kotlin
import de.fluxflow.flowquery.query.sorting.Sort.Companion.asc

@Document(collection = "notes")
data class NoteDocument(val id: String, val title: String, val priority: Int)

@Repository
class NoteRepository(factory: MongoFlowQueryRepositoryFactory) {
    private val notes: MongoFlowQueryRepository<NoteDocument> = factory.create(NoteDocument::class)

    fun findUrgent(pageIndex: Int): Page<NoteDocument> = notes.find {
        where { get(NoteDocument::priority).isGreaterThan(3) }
            .sort { get(NoteDocument::title).asc() }
            .paged(pageIndex, 20)
    }
}
```

The repository reads the collection that Spring Data maps for the given type
and executes on the application's `MongoTemplate`,
so results are read with your own converters and type mapping.
It supports the same filtering, sorting, projection, pagination
and first/single lookups as the built-in repositories.

The factory is meant for your own document types.
`create` rejects FluxFlow's own document types, such as `WorkflowDocument`, with an `IllegalArgumentException`;
query those through the FluxFlow services.

### Migrating from QueryableRepositoryImpl

!!! warning "Same template and database required"
    `QueryableRepositoryImpl` queries the `MongoTemplate` you pass to it.
    The factory always uses the `MongoTemplate` that Spring injects into FluxFlow's Mongo configuration.
    This migration is only equivalent if the existing repository uses that same template and database.
    A second template you selected explicitly is not carried over:
    the query would still succeed, but read the same collection name from the default database.

Repositories built on the deprecated `de.lise.fluxflow.mongo.query` API
needed a `DocumentFilter` per document type and a `QueryableRepositoryImpl` subclass:

```kotlin
// Before
class NoteDocumentFilter(
    private val title: MongoFilter<String>?,
) : DocumentFilter<NoteDocument> {
    override fun toCriteria(): Criteria = title?.apply(NoteDocument::title.name) ?: Criteria()
}

class QueryableNoteRepository(template: MongoTemplate) :
    QueryableRepositoryImpl<NoteDocument, NoteDocumentFilter>(template, NoteDocument::class)

val page = queryableNoteRepository.findAll(
    Query.withFilter<NoteDocumentFilter, Sort>(NoteDocumentFilter(MongoEqualFilter("Groceries")))
        .withPage(0, 20)
)
```

With the factory, the filter class and the repository subclass are no longer needed:

```kotlin
// After
val notes = factory.create(NoteDocument::class)

val page = notes.find {
    where { get(NoteDocument::title).isEqual("Groceries") }
        .sort { get(NoteDocument::title).asc() }
        .paged(0, 20)
}
```

Both variants return a `de.lise.fluxflow.query.pagination.Page`.

### Constraints and pipeline providers

`create` returns the concrete `MongoFlowQueryRepository`,
so `withConstraint(constraint)` is available on application repositories as well.
A constrained view consults the application's ordered `FluxFlowMongoQueryPipelineProvider` beans
with the document type and the constraint,
exactly as described for [workflow queries](#mongo-workflow-query-pipeline-extensions):
providers are resolved on each constrained execution,
calls without a constraint do not consult them,
and a constraint that no provider accepts fails with `QueryExecutionException`.

```kotlin
val visibleNotes = notes.withConstraint(constraint).find(FlowQuery.of<NoteDocument>())
```

Providers receive every root type,
so a provider should return `null` for document types it does not handle.

!!! warning "Limitation: type checks"
    [`isType`](#istype) does not inspect your class hierarchy.
    It compiles to an `$in` match on the type metadata field
    against the keys and binary class names of the non-abstract `model` and `value` entries
    of FluxFlow's trusted type registry that are assignable to the requested type.

    If no registered type is assignable to the requested type,
    the query fails with a `QueryExecutionException` that names the type.
    To query such a type, register it and its concrete subtypes
    as `value` entries in the [type registry](type-manifest.md).
    Documents written through your `MongoTemplate` carry the binary class name as type metadata,
    which a registration matches.
    A type mapped with `@TypeAlias` is stored under that alias instead
    and only matches if the alias is also the registered key.

    Registered subtypes are the complete inventory:
    if only some subtypes of the requested type are registered,
    documents of the others are still not found.
