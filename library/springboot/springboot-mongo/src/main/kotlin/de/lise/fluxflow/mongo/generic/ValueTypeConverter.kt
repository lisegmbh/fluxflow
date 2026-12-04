package de.lise.fluxflow.mongo.generic

import de.lise.fluxflow.mongo.generic.record.TypeRecordDecoder
import de.lise.fluxflow.mongo.generic.record.TypedRecords
import de.lise.fluxflow.reflection.types.TypeManifestException
import de.lise.fluxflow.reflection.types.TypeRegistry
import de.lise.fluxflow.reflection.types.TypeRole
import de.lise.fluxflow.reflection.types.UnknownTypeException
import org.springframework.core.convert.ConversionException
import org.springframework.core.convert.ConversionService
import org.bson.Document
import org.bson.types.Binary
import org.bson.types.Decimal128
import org.bson.types.ObjectId
import java.math.BigDecimal
import java.math.BigInteger
import java.net.MalformedURLException
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Period
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.IllformedLocaleException
import java.util.Locale
import java.util.UUID
import kotlin.reflect.KClass

/**
 * Reconstructs values using an immutable, exact snapshot of trusted value types.
 *
 * Persisted type names are never passed to a class loader. Application types must be registered
 * for the [TypeRole.VALUE] role. Common scalar and collection types are provided by a fixed table.
 */
class ValueTypeConverter private constructor(
    private val aliases: Map<String, KClass<*>>,
    private val normalizableContainerAliases: Set<String>,
    private val maxDepth: Int = DEFAULT_MAX_DEPTH,
    private val maxNodes: Int = DEFAULT_MAX_NODES,
    private val hostConversions: ConversionService? = null,
) {
    constructor(
        registry: TypeRegistry,
        maxDepth: Int = DEFAULT_MAX_DEPTH,
        maxNodes: Int = DEFAULT_MAX_NODES,
    ) : this(buildAliases(registry), BuiltInContainerAliases, maxDepth, maxNodes)

    init {
        require(maxDepth > 0) { "Value type maximum depth must be positive" }
        require(maxNodes > 0) { "Value type maximum node count must be positive" }
    }

    fun assertType(spec: TypeSpec, value: Any?): Any? =
        Traversal().assertType(spec, value, "value", 1)

    fun <TValue> toTypeSafeData(records: TypedRecords<TValue>): Map<String, TValue> {
        requireMatchingKeys(records.values, records.types)
        val specs = TypeRecordDecoder.toTypeSpecs(
            records.types,
            records.jvmTypes.snapshot(),
            maxDepth,
            maxNodes,
        )
        return convertMatchedData(specs, records.values)
    }

    fun <TValue> toTypeSafeData(
        specs: Map<String, TypeSpec>,
        values: Map<String, TValue>,
    ): Map<String, TValue> {
        requireMatchingKeys(values, specs)
        return convertMatchedData(specs, values)
    }

    private fun <TValue> convertMatchedData(
        specs: Map<String, TypeSpec>,
        values: Map<String, TValue>,
    ): Map<String, TValue> {
        val traversal = Traversal()
        return specs.mapValues { (key, spec) ->
            @Suppress("UNCHECKED_CAST")
            traversal.assertType(spec, values[key], "values[$key]", 1) as TValue
        }
    }

    /** Checks the immutable alias table without resolving or loading a class. */
    internal fun isRegistered(typeName: Any?): Boolean =
        typeName is String && typeName.isNotEmpty() && aliases.containsKey(typeName)

    /** Checks only the fixed, role-independent aliases supported without an application registry. */
    internal fun isBuiltIn(typeName: Any?): Boolean = BuiltInsOnly.isRegistered(typeName)

    private fun resolve(typeName: String): KClass<*> =
        aliases[typeName] ?: throw UnknownTypeException(TypeRole.VALUE, typeName)

    private fun requireMatchingKeys(values: Map<String, *>, specs: Map<String, *>) {
        if (values.keys != specs.keys) {
            val missingTypes = values.keys - specs.keys
            val missingValues = specs.keys - values.keys
            throw ValueTypeConversionException(
                "Value type metadata keys do not match value keys: " +
                        "missing types=$missingTypes, missing values=$missingValues."
            )
        }
    }

    private inner class Traversal {
        private val active = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<TypeSpec, Boolean>()
        )
        private val activeUntypedContainers = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<Any, Boolean>()
        )
        private val activeHashContainers = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<Any, Boolean>()
        )
        private var nodes = 0

        fun assertType(spec: TypeSpec, value: Any?, path: String, depth: Int): Any? {
            visitNode(path, depth)
            if (!active.add(spec)) {
                throw ValueTypeConversionException("Cyclic value type graph detected at '$path'.")
            }

            return try {
                when (spec) {
                    is NullType -> assertNull(value, path)
                    is SimpleType -> assertSimple(spec, value, path, depth)
                    is CollectionType -> assertCollection(spec, value, path, depth)
                    else -> throw ValueTypeConversionException(
                        "Unsupported value type specification '${spec::class.java.name}' at '$path'."
                    )
                }
            } finally {
                active.remove(spec)
            }
        }

        private fun assertNull(value: Any?, path: String): Any? {
            if (value != null) {
                throw ValueTypeConversionException("Expected null at '$path'.")
            }
            return null
        }

        private fun assertSimple(
            spec: SimpleType,
            value: Any?,
            path: String,
            depth: Int,
        ): Any? {
            val type = resolve(spec.typeName)
            if (value is Set<*>) {
                assertHashSafe(value, path, depth)
            }
            if (spec.typeName == ZONE_REGION_TYPE_NAME && value is ZoneOffset) {
                throw ValueTypeConversionException("Zone region at '$path' must not be an offset zone.")
            }
            if (type == Locale::class && value is Locale) {
                assertLocaleFidelity(value, path)
            }
            if (spec.typeName == Document::class.java.name && type == Document::class && value is Map<*, *>) {
                if (value.keys.any { it !is String }) {
                    throw ValueTypeConversionException("Document keys must be strings at '$path'.")
                }
                assertUntypedMap(value, path, depth)
                if (value is Document) return value
                return Document().apply {
                    value.forEach { (key, nestedValue) -> this[key as String] = nestedValue }
                }
            }
            if (type.isInstance(value)) {
                if (value is Map<*, *>) {
                    assertUntypedMap(value, path, depth)
                }
                return value
            }

            if (spec.typeName in normalizableContainerAliases && value is Collection<*>) {
                if (Set::class.java.isAssignableFrom(type.java)) {
                    assertHashSafe(value, path, depth)
                    return value.toSet()
                }
                if (List::class.java.isAssignableFrom(type.java)) {
                    return value.toList()
                }
            }

            if (spec.typeName in normalizableContainerAliases &&
                value is Map<*, *> &&
                Map::class.java.isAssignableFrom(type.java)
            ) {
                assertUntypedMap(value, path, depth)
                return value
            }

            if (value is Int && type == Byte::class && value in Byte.MIN_VALUE..Byte.MAX_VALUE) {
                return value.toByte()
            }
            if (value is Int && type == Short::class && value in Short.MIN_VALUE..Short.MAX_VALUE) {
                return value.toShort()
            }
            if (value is Double && type == Float::class) {
                // BSON widens Float to Double. Keep exact bits (including signed zero); canonicalize NaN.
                if (value.isNaN()) return Float.NaN
                val restored = value.toFloat()
                if (restored.toDouble().toRawBits() == value.toRawBits()) return restored
            }

            if (type == BigInteger::class) {
                try {
                    if (value is String) return BigInteger(value)
                    if (value is Decimal128 && !value.isNaN && !value.isInfinite) {
                        return value.bigDecimalValue().toBigIntegerExact()
                    }
                } catch (_: NumberFormatException) {
                    // Malformed strings must retain the registered type mismatch below.
                } catch (_: ArithmeticException) {
                    // Fractional and non-finite decimal values cannot represent an integer.
                }
            }
            if (type == BigDecimal::class) {
                try {
                    if (value is String) return BigDecimal(value)
                    if (value is Decimal128 && !value.isNaN && !value.isInfinite) return value.bigDecimalValue()
                } catch (_: NumberFormatException) {
                    // Malformed scalar input follows the same bounded conversion failure below.
                } catch (_: ArithmeticException) {
                    // Decimal128 states without a BigDecimal representation must not pass through.
                }
            }

            if (value is String) {
                val restored = restoreBuiltinString(type, value, path)
                if (restored != null) {
                    if (spec.typeName == ZONE_REGION_TYPE_NAME && restored is ZoneOffset) {
                        throw ValueTypeConversionException("Zone region at '$path' must not be an offset zone.")
                    }
                    return restored
                }
            }

            if (value is String && type == URL::class) {
                try {
                    return URL(value)
                } catch (_: MalformedURLException) {
                    // Parsing does not connect or resolve the URL; malformed forms retain the type mismatch below.
                }
            }
            if (value is Date && type in HostDateTypes && hostConversions != null) {
                try {
                    val restored = hostConversions.convert(value, type.java)
                    if (restored != null && type.isInstance(restored)) return restored
                } catch (failure: ConversionException) {
                    throw ValueTypeConversionException(
                        "Host date conversion failed for registered type '${spec.typeName}' at '$path'.", failure
                    )
                }
            }
            if (value is Date && type == Instant::class) {
                return value.toInstant()
            }
            if (value is String && type == Char::class && value.length == 1) {
                return value.single()
            }
            if (value is String && type.java.isEnum) {
                @Suppress("UNCHECKED_CAST")
                val constants = type.java.enumConstants as Array<out Enum<*>>
                return constants.firstOrNull { it.name == value }
                    ?: throw ValueTypeConversionException(
                        "Value '$value' is not a constant of '${type.java.name}' at '$path'."
                    )
            }

            throw ValueTypeConversionException(
                "Value at '$path' is not compatible with registered type '${spec.typeName}'."
            )
        }

        private fun assertUntypedMap(value: Map<*, *>, path: String, depth: Int) {
            withUntypedContainer(value, path) {
                value.entries.forEachIndexed { index, (key, nestedValue) ->
                    val keyPath = if (key is String) "$path[$key]" else "$path[$index]"
                    inspectUntypedValue(nestedValue, keyPath, depth + 1)
                }
            }
        }

        private fun assertLocaleFidelity(value: Locale, path: String) {
            val restored = restoreBuiltinString(Locale::class, value.toString(), path)
            if (restored != value) {
                throw ValueTypeConversionException(
                    "Locale at '$path' cannot be persisted without losing its script, variant or extensions."
                )
            }
        }
        private fun inspectUntypedValue(value: Any?, path: String, depth: Int) {
            visitNode(path, depth)
            when (value) {
                is Locale -> assertLocaleFidelity(value, path)
                is Enum<*> -> throw ValueTypeConversionException(
                    "Enum values inside maps require explicit type metadata at '$path'."
                )
                is Map<*, *> -> assertUntypedMap(value, path, depth)
                is Collection<*> -> withUntypedContainer(value, path) {
                    if (value is Set<*>) {
                        assertHashSafe(value, path, depth)
                    }
                    value.forEachIndexed { index, element ->
                        inspectUntypedValue(element, "$path[$index]", depth + 1)
                    }
                }
                is Array<*> -> withUntypedContainer(value, path) {
                    value.forEachIndexed { index, element ->
                        inspectUntypedValue(element, "$path[$index]", depth + 1)
                    }
                }
            }
        }

        // Collection and map hash codes recursively hash their elements, keys and values.
        // URL.hashCode may resolve a host, so reject it before creating any hashed set.
        private fun assertHashSafe(value: Any?, path: String, depth: Int) {
            visitNode(path, depth)
            if (value is URL) {
                throw ValueTypeConversionException("URL values are not allowed in sets at '$path'.")
            }
            if (value !is Collection<*> && value !is Map<*, *>) return
            if (!activeHashContainers.add(value)) {
                throw ValueTypeConversionException("Cyclic set element detected at '$path'.")
            }
            try {
                when (value) {
                    is Collection<*> -> value.forEachIndexed { index, element ->
                        assertHashSafe(element, "$path[$index]", depth + 1)
                    }
                    is Map<*, *> -> value.entries.forEachIndexed { index, entry ->
                        assertHashSafe(entry.key, "$path[$index].key", depth + 1)
                        assertHashSafe(entry.value, "$path[$index].value", depth + 1)
                    }
                }
            } finally {
                activeHashContainers.remove(value)
            }
        }

        private inline fun withUntypedContainer(
            value: Any,
            path: String,
            inspect: () -> Unit,
        ) {
            if (!activeUntypedContainers.add(value)) {
                throw ValueTypeConversionException(
                    "Cyclic untyped map value detected at '$path'."
                )
            }
            try {
                inspect()
            } finally {
                activeUntypedContainers.remove(value)
            }
        }

        private fun visitNode(path: String, depth: Int) {
            nodes++
            if (nodes > maxNodes) {
                throw ValueTypeConversionException(
                    "Value type graph exceeds the maximum node count of $maxNodes at '$path'."
                )
            }
            if (depth > maxDepth) {
                throw ValueTypeConversionException(
                    "Value type graph exceeds the maximum depth of $maxDepth at '$path'."
                )
            }
        }

        private fun assertCollection(
            spec: CollectionType,
            value: Any?,
            path: String,
            depth: Int,
        ): Any? {
            val collection = value as? Collection<*>
                ?: throw ValueTypeConversionException("Expected a collection at '$path'.")
            if (collection.size != spec.componentTypes.size) {
                throw ValueTypeConversionException(
                    "Collection value and type metadata sizes differ at '$path': " +
                            "${collection.size} values, ${spec.componentTypes.size} types."
                )
            }
            var unchanged = true
            val elements = collection.mapIndexed { index, element ->
                assertType(
                    spec.componentTypes[index],
                    element,
                    "$path[$index]",
                    depth + 1,
                ).also { restored -> if (restored !== element) unchanged = false }
            }
            // Keep compatible application containers without mutation or reflective construction.
            // Identity avoids calling user equals/hashCode while checking validated elements.
            val originalType = spec.collectionType as? SimpleType
            val validated = if (unchanged && originalType != null && resolve(originalType.typeName).isInstance(collection)) {
                collection
            } else {
                elements
            }
            return assertType(spec.collectionType, validated, "$path.collection", depth + 1)
        }
    }

    private data class AliasRegistration(
        val alias: String,
        val type: KClass<*>,
    )

    companion object {
        private const val ZONE_REGION_TYPE_NAME = "java.time.ZoneRegion"

        private fun restoreBuiltinString(type: KClass<*>, value: String, path: String): Any? {
            return try {
                when (type) {
                    Duration::class -> Duration.parse(value)
                    Period::class -> Period.parse(value)
                    LocalDate::class -> LocalDate.parse(value)
                    ZoneId::class -> ZoneId.of(value)
                    ZoneOffset::class -> ZoneOffset.of(value)
                    URI::class -> URI(value)
                    Locale::class -> restoreLocale(value)
                    else -> null
                }
            } catch (failure: DateTimeException) {
                throw ValueTypeConversionException("Invalid built-in string value at '$path'.", failure)
            } catch (failure: URISyntaxException) {
                throw ValueTypeConversionException("Invalid URI value at '$path'.", failure)
            } catch (failure: IllformedLocaleException) {
                throw ValueTypeConversionException("Invalid Locale value at '$path'.", failure)
            } catch (failure: IllegalArgumentException) {
                throw ValueTypeConversionException("Invalid Locale value at '$path'.", failure)
            }
        }

        /** Inverts the fixed Mongo Locale.toString writer, including scripts and extensions. */
        private fun restoreLocale(value: String): Locale {
            if (value.isEmpty()) return Locale.ROOT
            val parts = value.split("_#", limit = 2)
            val baseParts = parts[0].split('_', limit = 3)
            val base = Locale(
                baseParts[0],
                baseParts.getOrElse(1) { "" },
                baseParts.getOrElse(2) { "" },
            )
            // Locale constructors restore legacy ja_JP_JP and th_TH_TH extensions themselves.
            if (base.toString() == value) return base
            require(parts.size == 2) { "Locale representation is not canonical" }
            val suffix = parts[1].split('_', limit = 2)
            val builder = Locale.Builder().setLocale(base)
            val extensions = if (suffix[0].length == 4 && suffix[0].all(Char::isLetter)) {
                builder.setScript(suffix[0])
                suffix.getOrElse(1) { "" }
            } else {
                require(suffix.size == 1) { "Invalid Locale suffix" }
                suffix[0]
            }
            if (extensions.isNotEmpty()) {
                val extensionLocale = Locale.Builder().setLanguageTag("und-$extensions").build()
                require(extensionLocale.extensionKeys.isNotEmpty()) { "Missing Locale extensions" }
                extensionLocale.extensionKeys.forEach { key ->
                    builder.setExtension(key, extensionLocale.getExtension(key))
                }
            }
            val restored = builder.build()
            require(restored.toString() == value) { "Locale representation loses information" }
            return restored
        }

        private const val DEFAULT_MAX_DEPTH = 100
        private const val DEFAULT_MAX_NODES = 100_000

        // The host determines JSR-310 system-zone versus native UTC semantics for these fixed scalar types.
        private val HostDateTypes = setOf(LocalDate::class, LocalTime::class, LocalDateTime::class)

        internal fun withHostConversions(registry: TypeRegistry, conversions: ConversionService): ValueTypeConverter =
            ValueTypeConverter(buildAliases(registry), BuiltInContainerAliases, hostConversions = conversions)
        private val BuiltInRegistrations = builtInRegistrations()
        private val BuiltInContainerAliases = BuiltInRegistrations
            .filter { registration ->
                registration.type == List::class ||
                        registration.type == Set::class ||
                        registration.type == Map::class
            }
            .mapTo(mutableSetOf(), AliasRegistration::alias)

        internal val BuiltInsOnly = ValueTypeConverter(
            buildAliasMap(BuiltInRegistrations),
            BuiltInContainerAliases,
            DEFAULT_MAX_DEPTH,
            DEFAULT_MAX_NODES,
        )

        /** Returns the immutable converter used by legacy constructors without a registry. */
        fun builtInsOnly(): ValueTypeConverter = BuiltInsOnly

        private fun buildAliases(registry: TypeRegistry): Map<String, KClass<*>> {
            val registryTypes = registry.entries
                .filter { it.role == TypeRole.VALUE }
                .map { entry ->
                    AliasRegistration(entry.key, entry.type)
                }
            return buildAliasMap(BuiltInRegistrations + registryTypes)
        }

        private fun buildAliasMap(registrations: List<AliasRegistration>): Map<String, KClass<*>> =
            registrations
                .groupBy(AliasRegistration::alias)
                .mapValues { (alias, matches) ->
                    val types = matches.map(AliasRegistration::type).distinct()
                    if (types.size != 1) {
                        throw TypeManifestException(
                            "Value type alias '$alias' resolves to multiple classes: " +
                                    types.joinToString { it.java.name }
                        )
                    }
                    types.single()
                }
                .toMap()

        private fun builtInRegistrations(): List<AliasRegistration> {
            val registrations = mutableListOf<AliasRegistration>()
            fun register(type: KClass<*>, vararg extraAliases: String) {
                val aliases = buildSet {
                    add(type.java.name)
                    type.java.canonicalName?.let(::add)
                    type.qualifiedName?.let(::add)
                    addAll(extraAliases)
                }
                registrations += aliases.map { AliasRegistration(it, type) }
            }

            register(Boolean::class, "boolean", "java.lang.Boolean")
            register(Byte::class, "byte", "java.lang.Byte")
            register(Short::class, "short", "java.lang.Short")
            register(Int::class, "int", "java.lang.Integer")
            register(Long::class, "long", "java.lang.Long")
            register(Float::class, "float", "java.lang.Float")
            register(Double::class, "double", "java.lang.Double")
            register(Char::class, "char", "java.lang.Character")
            register(String::class)
            register(BigInteger::class)
            register(BigDecimal::class)
            register(UUID::class)
            register(Date::class)
            register(Instant::class)
            register(LocalDate::class)
            register(LocalDateTime::class)
            register(LocalTime::class)
            register(Duration::class)
            register(Period::class)
            register(ZoneId::class, ZONE_REGION_TYPE_NAME)
            register(ZoneOffset::class)
            register(Locale::class)
            register(URI::class)
            register(URL::class)
            register(ObjectId::class)
            register(Decimal128::class)
            register(Binary::class)

            register(
                List::class,
                "java.util.Collection",
                "kotlin.collections.Collection",
                "java.util.List",
                "kotlin.collections.List",
                "java.util.ArrayList",
                "java.util.LinkedList",
                "java.util.Vector",
                "java.util.Stack",
                "java.util.Arrays.ArrayList",
                "java.util.Collections.EmptyList",
                "java.util.Collections.SingletonList",
                "java.util.Collections.UnmodifiableList",
                "java.util.Collections.UnmodifiableRandomAccessList",
                "java.util.Collections.SynchronizedList",
                "java.util.Collections.SynchronizedRandomAccessList",
                "java.util.Collections.CheckedList",
                "java.util.Collections.CheckedRandomAccessList",
                "java.util.ImmutableCollections.List12",
                "java.util.ImmutableCollections.ListN",
                "kotlin.collections.EmptyList",
            )
            register(
                Set::class,
                "java.util.Set",
                "kotlin.collections.Set",
                "java.util.HashSet",
                "java.util.LinkedHashSet",
                "java.util.TreeSet",
                "java.util.RegularEnumSet",
                "java.util.JumboEnumSet",
                "java.util.Collections.EmptySet",
                "java.util.Collections.SingletonSet",
                "java.util.Collections.UnmodifiableSet",
                "java.util.Collections.SynchronizedSet",
                "java.util.Collections.CheckedSet",
                "java.util.ImmutableCollections.Set12",
                "java.util.ImmutableCollections.SetN",
                "kotlin.collections.EmptySet",
            )
            register(
                Map::class,
                "java.util.Map",
                "kotlin.collections.Map",
                "java.util.HashMap",
                "java.util.LinkedHashMap",
                "java.util.TreeMap",
                "java.util.Collections.EmptyMap",
                "java.util.Collections.SingletonMap",
                "java.util.Collections.UnmodifiableMap",
                "java.util.Collections.SynchronizedMap",
                "java.util.Collections.CheckedMap",
                "java.util.ImmutableCollections.Map1",
                "java.util.ImmutableCollections.MapN",
                "kotlin.collections.EmptyMap",
            )
            register(Document::class)

            return registrations
        }
    }
}
