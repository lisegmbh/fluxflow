package de.lise.fluxflow.mongo.security.production

import de.lise.fluxflow.mongo.generic.CollectionType
import de.lise.fluxflow.mongo.generic.NullType
import de.lise.fluxflow.mongo.generic.SimpleType
import de.lise.fluxflow.mongo.generic.TypeSpec
import de.lise.fluxflow.mongo.generic.ValueTypeConversionException
import de.lise.fluxflow.mongo.generic.ValueTypeConverter
import de.lise.fluxflow.mongo.generic.withData
import de.lise.fluxflow.mongo.generic.record.CollectionTypeRecord
import de.lise.fluxflow.mongo.generic.record.JvmTypeMapping
import de.lise.fluxflow.mongo.generic.record.JvmTypeRecord
import de.lise.fluxflow.mongo.generic.record.TypeRecord
import de.lise.fluxflow.mongo.generic.record.TypeRecordEntry
import de.lise.fluxflow.mongo.generic.record.TypeReference
import de.lise.fluxflow.mongo.generic.record.TypedRecords
import de.lise.fluxflow.mongo.security.fixtures.MODEL_TYPE_ALIAS
import de.lise.fluxflow.mongo.security.fixtures.SecurityTestWorkflowModel
import de.lise.fluxflow.mongo.security.fixtures.securityTestEntry
import de.lise.fluxflow.reflection.types.TypeManifestEntry
import de.lise.fluxflow.reflection.types.TypeManifestException
import de.lise.fluxflow.reflection.types.TypeRegistry
import de.lise.fluxflow.reflection.types.TypeRole
import de.lise.fluxflow.reflection.types.UnknownTypeException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.context.support.GenericApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.net.InetAddress
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.util.Collections
import java.util.Date
import java.util.EnumSet
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ValueTypeConverterSecurityTest {
    @Test
    fun `EnumSet runtime values and stored names retain set semantics in both formats`() {
        val converter = ValueTypeConverter(registry(
            valueEntry(requireNotNull(TrustedEnum::class.qualifiedName), TrustedEnum::class.java),
            valueEntry(requireNotNull(JumboEnum::class.qualifiedName), JumboEnum::class.java),
        ))
        val cases = listOf(
            EnumSet.noneOf(TrustedEnum::class.java),
            EnumSet.of(TrustedEnum.FIRST),
            EnumSet.allOf(TrustedEnum::class.java),
            EnumSet.noneOf(JumboEnum::class.java),
            EnumSet.of(JumboEnum.E00, JumboEnum.E64),
        )
        cases.forEach { source ->
            val spec = TypeSpec.fromValue(source)
            assertThat(converter.assertType(spec, source)).isEqualTo(source)
            val stored = mapOf<String, Any?>("selection" to source.map { it.name })
            val records = TypedRecords.fromData(mapOf<String, Any?>("selection" to source)).copy(values = stored)

            val legacy = converter.toTypeSafeData(mapOf("selection" to spec), stored)["selection"]
            val current = records.toTypeSafeData(converter)["selection"]

            assertThat(legacy).isInstanceOf(Set::class.java).isEqualTo(source)
            assertThat(current).isInstanceOf(Set::class.java).isEqualTo(source)
            assertThat(stored["selection"]).isEqualTo(source.map { it.name })
        }
    }

    @Test
    fun `EnumSet aliases reject unregistered elements and invalid enum names`() {
        val converter = converter("trusted-enum", TrustedEnum::class.java)
        listOf("java.util.RegularEnumSet", "java.util.JumboEnumSet").forEach { container ->
            val unknown = CollectionType(SimpleType(container), listOf(SimpleType("unregistered-enum")))
            val failure = org.junit.jupiter.api.assertThrows<UnknownTypeException> {
                converter.assertType(unknown, listOf("FIRST"))
            }
            assertThat(failure.role).isEqualTo(TypeRole.VALUE)
            assertThat(failure.key).isEqualTo("unregistered-enum")
            val spec = CollectionType(SimpleType(container), listOf(SimpleType("trusted-enum")))
            listOf("first", "MISSING").forEach { name ->
                assertThatThrownBy { converter.assertType(spec, listOf(name)) }
                    .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            }
        }
    }

    @Test
    fun `EnumSet support does not authorize other container names`() {
        listOf("java.util.UnknownEnumSet", "java.util.EnumSet", TrustedSet::class.java.name).forEach { name ->
            val failure = org.junit.jupiter.api.assertThrows<UnknownTypeException> {
                ValueTypeConverter.builtInsOnly().assertType(CollectionType(SimpleType(name), emptyList()), emptyList<Any>())
            }
            assertThat(failure.role).isEqualTo(TypeRole.VALUE)
            assertThat(failure.key).isEqualTo(name)
        }
    }

    @Test
    fun `fixed BSON document alias normalizes maps and retains native identity`() {
        val spec = SimpleType(org.bson.Document::class)
        val normalized = spec.assertType(mapOf("inner" to "safe"))
        assertThat(normalized).isExactlyInstanceOf(org.bson.Document::class.java)
            .isEqualTo(org.bson.Document("inner", "safe"))
        val native = org.bson.Document("inner", "safe")
        assertThat(spec.assertType(native)).isSameAs(native)
    }

    @Test
    fun `application document aliases do not authorize map normalization`() {
        val converter = ValueTypeConverter(registry(valueEntry("custom-document", org.bson.Document::class.java)))
        val spec = SimpleType("custom-document")
        val native = org.bson.Document("inner", "safe")
        assertThat(converter.assertType(spec, native)).isSameAs(native)
        assertThatThrownBy { converter.assertType(spec, mapOf("inner" to "safe")) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
    }

    @Test
    fun `registered BSON document subclasses retain identity and reject base maps`() {
        val converter = ValueTypeConverter(registry(valueEntry("document-subclass", TrustedDocument::class.java)))
        val spec = SimpleType("document-subclass")
        val native = TrustedDocument().apply { put("inner", "safe") }
        assertThat(converter.assertType(spec, native)).isSameAs(native)
        listOf(mapOf("inner" to "safe"), org.bson.Document("inner", "safe")).forEach { source ->
            assertThatThrownBy { converter.assertType(spec, source) }
                .isExactlyInstanceOf(ValueTypeConversionException::class.java)
        }
    }

    @Test
    fun `BSON document normalization rejects non string keys`() {
        assertThatThrownBy { SimpleType(org.bson.Document::class).assertType(mapOf(42 to "unsafe")) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
    }

    @Test
    fun `BSON document normalization rejects invalid nested values before copying`() {
        val cyclic = linkedMapOf<String, Any?>().apply { put("self", this) }
        val values = listOf(
            mapOf("state" to TrustedEnum.FIRST),
            cyclic,
            mapOf("items" to listOf(mapOf("locale" to java.util.Locale.Builder().setScript("Latn").build()))),
        )
        values.forEach { value ->
            assertThatThrownBy { SimpleType(org.bson.Document::class).assertType(value) }
                .isExactlyInstanceOf(ValueTypeConversionException::class.java)
        }
    }

    @Test
    fun `native values without a default Mongo round trip require explicit registration`() {
        val unsupported = listOf(
            java.time.Year.of(2026),
            java.time.YearMonth.of(2026, 10),
            java.time.OffsetDateTime.parse("2026-10-12T10:15:30+02:00"),
            java.time.OffsetTime.parse("10:15:30+02:00"),
            java.time.ZonedDateTime.parse("2026-10-12T10:15:30+02:00[Europe/Berlin]"),
            Unit,
        )
        unsupported.forEach { value ->
            assertThatThrownBy { SimpleType(value::class).assertType(value) }
                .isExactlyInstanceOf(UnknownTypeException::class.java)
        }
    }

    @Test
    fun `region zone metadata rejects native and encoded offset zones`() {
        val spec = SimpleType("java.time.ZoneRegion")
        listOf(java.time.ZoneId.of("+02:00"), "+02:00").forEach { source ->
            assertThatThrownBy { spec.assertType(source) }
                .isExactlyInstanceOf(ValueTypeConversionException::class.java)
        }
    }

    @Test
    fun `untyped maps reject nested locales whose text loses information`() {
        val invalidLocales = listOf(
            java.util.Locale.Builder().setScript("Latn").build(),
            java.util.Locale.Builder().setUnicodeLocaleKeyword("ca", "japanese").build(),
        )
        invalidLocales.forEach { locale ->
            val nested = mapOf("items" to listOf(mapOf("locale" to locale)))
            assertThatThrownBy { SimpleType(Map::class).assertType(nested) }
                .isExactlyInstanceOf(ValueTypeConversionException::class.java)
        }
        val valid = mapOf("locale" to java.util.Locale.GERMANY)
        assertThat(SimpleType(Map::class).assertType(valid)).isEqualTo(valid)
    }

    @Test
    fun `builtin text values reject malformed strings and other scalar sources`() {
        val malformed = listOf(
            java.time.Duration::class to "not-duration",
            java.time.Period::class to "not-period",
            java.time.ZoneId::class to "Missing/Zone",
            java.net.URI::class to "http://[",
            java.util.Locale::class to "en_US_#@",
        )
        malformed.forEach { (type, invalid) ->
            listOf(invalid, 42, true).forEach { source ->
                assertThatThrownBy { ValueTypeConverter.builtInsOnly().assertType(SimpleType(type), source) }
                    .describedAs("Invalid source '%s' for %s", source, type)
                    .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            }
        }
    }

    @Test
    fun `ISO LocalDate strings restore through current and legacy typed records`() {
        val converter = ValueTypeConverter.builtInsOnly()
        val date = LocalDate.of(2026, 3, 29)
        val leapDay = LocalDate.of(2024, 2, 29)
        val expected = mapOf(
            "scalar" to date,
            "list" to listOf(date, leapDay),
            "native" to leapDay,
            "nullable" to null,
            "untyped" to mapOf("date" to "2026-03-29"),
        )
        val stored = expected + mapOf(
            "scalar" to "2026-03-29",
            "list" to listOf("2026-03-29", "2024-02-29"),
        )
        val current = TypedRecords.fromData(expected).copy(values = stored)
        val legacy = expected.mapValues { TypeSpec.fromValue(it.value) }

        assertThat(current.toTypeSafeData(converter)).isEqualTo(expected)
        assertThat(converter.toTypeSafeData(legacy, stored)).isEqualTo(expected)
        assertThat(converter.assertType(SimpleType(LocalDate::class), leapDay)).isSameAs(leapDay)
    }

    @Test
    fun `LocalDate ISO parsing rejects invalid dates and scalar shapes`() {
        val converter = ValueTypeConverter.builtInsOnly()
        val types = mapOf("calendarDay" to SimpleType(LocalDate::class))
        val invalidStrings = listOf("2026-02-29", "2026-13-01", "2026-3-9", "29.03.2026", "2026-03-29T00:00:00Z", "")
        invalidStrings.forEach { invalid ->
            assertThatThrownBy { converter.toTypeSafeData(types, mapOf("calendarDay" to invalid)) }
                .describedAs("Invalid ISO LocalDate '%s'", invalid)
                .isExactlyInstanceOf(ValueTypeConversionException::class.java)
                .hasMessageContaining("values[calendarDay]")
                .hasCauseInstanceOf(DateTimeParseException::class.java)
        }
        listOf(42, true).forEach { invalid ->
            assertThatThrownBy { converter.toTypeSafeData(types, mapOf("calendarDay" to invalid)) }
                .isExactlyInstanceOf(ValueTypeConversionException::class.java)
        }
    }

    @Test
    fun `ISO LocalDate parsing does not bypass VALUE type checks`() {
        val converter = ValueTypeConverter(registry(
            securityTestEntry(TypeRole.MODEL, MODEL_TYPE_ALIAS, SecurityTestWorkflowModel::class.java.name),
        ))
        listOf("unknown.calendar-date", MODEL_TYPE_ALIAS).forEach { key ->
            listOf("2026-03-29", "2026-02-29").forEach { source ->
                val failure = org.junit.jupiter.api.assertThrows<UnknownTypeException> {
                    converter.assertType(SimpleType(key), source)
                }
                assertThat(failure.role).isEqualTo(TypeRole.VALUE)
                assertThat(failure.key).isEqualTo(key)
            }
        }
    }

    @Test
    fun `V04 decoding snapshot is isolated from later source mutations`() {
        val mapping = JvmTypeMapping(mutableListOf(
            TypeRecordEntry(List::class.java.name, "list"),
            TypeRecordEntry(String::class.java.name, "value"),
        ))
        val children = object : AbstractList<TypeRecord>() {
            override val size: Int = 1
            override fun get(index: Int): TypeRecord {
                mapping.entries.clear()
                return JvmTypeRecord(TypeReference("value"))
            }
        }
        val record = CollectionTypeRecord(JvmTypeRecord(TypeReference("list")), children)

        assertThat(record.toTypeSpec(mapping).assertType(listOf("safe"))).isEqualTo(listOf("safe"))
        assertThat(mapping.entries).isEmpty()
    }

    @Test
    fun `V04 snapshots reject identical duplicate references even when unused`() {
        val entry = TypeRecordEntry(String::class.java.name, "duplicate")
        val records = TypedRecords(
            JvmTypeMapping(mutableListOf(entry, entry)),
            emptyMap<String, Any?>(),
            emptyMap(),
        )

        assertThatThrownBy { records.toTypeSafeData() }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("duplicate")
    }

    @Test
    fun `V04 custom collections are not mutated to reconstruct their elements`() {
        val converter = ValueTypeConverter(registry(
            valueEntry(requireNotNull(TrustedList::class.java.canonicalName), TrustedList::class.java),
        ))
        val date = Date.from(Instant.parse("2026-10-12T08:00:00Z"))
        val custom = TrustedList().apply { add(date) }
        val spec = CollectionType(SimpleType(TrustedList::class), listOf(SimpleType(Instant::class)))

        assertThatThrownBy { converter.assertType(spec, custom) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("not compatible")
        assertThat(custom.single()).isSameAs(date)
    }

    @Test
    fun `V04 record decoding reads JVM mappings once despite repeated references`() {
        val entries = CountingEntries(MutableList(1_000) { index ->
            TypeRecordEntry(String::class.java.name, "value-$index")
        }.apply { add(TypeRecordEntry(List::class.java.name, "list")) })
        val record = CollectionTypeRecord(
            JvmTypeRecord(TypeReference("list")),
            List(1_000) { JvmTypeRecord(TypeReference("value-0")) },
        )

        val decoded = record.toTypeSpec(JvmTypeMapping(entries))

        assertThat(decoded.assertType(List(1_000) { "safe" })).isEqualTo(List(1_000) { "safe" })
        assertThat(entries.reads).isLessThanOrEqualTo(2 * entries.size)
    }

    @Test
    fun `V03 typed records retain registered collection instances with nested containers`() {
        val converter = ValueTypeConverter(registry(
            valueEntry(requireNotNull(TrustedList::class.java.canonicalName), TrustedList::class.java),
            valueEntry(requireNotNull(TrustedSet::class.java.canonicalName), TrustedSet::class.java),
        ))
        val customList = TrustedList().apply { add(listOf("safe")); add(setOf("nested")) }
        val customSet = TrustedSet().apply { add(listOf("safe")); add("second") }
        val records = TypedRecords.fromData(mapOf("list" to customList, "set" to customSet))

        val restored = records.toTypeSafeData(converter)

        assertThat(restored["list"]).isSameAs(customList)
        assertThat(restored["set"]).isSameAs(customSet)
        assertThat(customList).containsExactly(listOf("safe"), setOf("nested"))
        assertThat(customSet).containsExactly(listOf("safe"), "second")
    }

    @Test
    fun `V04 nested URLs and existing URL sets cannot bypass hash safety`() {
        var resolutions = 0
        val handler = object : URLStreamHandler() {
            override fun openConnection(url: URL): URLConnection = error("Network access is forbidden")
            override fun getHostAddress(url: URL): InetAddress? {
                resolutions++
                return null
            }
        }
        val url = URL(null, "http://nested.example.invalid/value", handler)
        val converter = ValueTypeConverter.builtInsOnly()
        val identitySet = Collections.newSetFromMap(java.util.IdentityHashMap<URL, Boolean>()).apply { add(url) }
        val identityMap = java.util.IdentityHashMap<URL, String>().apply { put(url, "safe") }
        val cases = listOf(
            SimpleType(List::class) to listOf(listOf(url), listOf("safe")),
            SimpleType(Map::class) to listOf(mapOf("url" to url), mapOf("safe" to "value")),
            SimpleType(Map::class) to listOf(identityMap, mapOf("safe" to "value")),
        )
        cases.forEach { (elementType, values) ->
            val spec = CollectionType(SimpleType(Set::class), List(2) { elementType })
            assertThatThrownBy { converter.assertType(spec, values) }
                .isExactlyInstanceOf(ValueTypeConversionException::class.java)
                .hasMessageContaining("URL")
            assertThat(resolutions).isZero()
        }
        assertThatThrownBy { converter.assertType(SimpleType(Set::class), identitySet) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("URL")
        assertThatThrownBy { converter.assertType(SimpleType(Map::class), mapOf("set" to identitySet)) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("URL")
        assertThat(resolutions).isZero()
        assertThat(converter.assertType(SimpleType(URL::class), url)).isSameAs(url)
        assertThat(converter.assertType(SimpleType(List::class), listOf(url))).isInstanceOf(List::class.java)
        assertThat(resolutions).isZero()
    }

    @Test
    fun `V04 URL sets are rejected before host resolution`() {
        var resolutions = 0
        val handler = object : URLStreamHandler() {
            override fun openConnection(url: URL): URLConnection = error("Network access is forbidden")
            override fun getHostAddress(url: URL): InetAddress? {
                resolutions++
                return null
            }
        }
        val urls = listOf(
            URL(null, "http://first.example.invalid/value", handler),
            URL(null, "http://second.example.invalid/value", handler),
        )
        val spec = CollectionType(SimpleType(Set::class), List(2) { SimpleType(URL::class) })

        assertThatThrownBy { ValueTypeConverter.builtInsOnly().assertType(spec, urls) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("URL")
        assertThat(resolutions).isZero()
    }

    @Test
    fun `V03 registered enum accepts exact key binary and canonical registrations`() {
        val type = TrustedEnum::class.java
        val converter = ValueTypeConverter(
            registry(
                valueEntry("trusted-enum", type),
                valueEntry(type.name, type),
                valueEntry(requireNotNull(type.canonicalName), type),
            )
        )

        assertThat(converter.assertType(SimpleType("trusted-enum"), "FIRST"))
            .isEqualTo(TrustedEnum.FIRST)
        assertThat(converter.assertType(SimpleType(TrustedEnum::class.java.name), "SECOND"))
            .isEqualTo(TrustedEnum.SECOND)
        assertThat(
            converter.assertType(
                SimpleType(requireNotNull(TrustedEnum::class.java.canonicalName)),
                "FIRST",
            )
        ).isEqualTo(TrustedEnum.FIRST)
        assertThatThrownBy { converter.assertType(SimpleType("trusted-enum"), "first") }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
    }

    @Test
    fun `V03 registered enums preserve case-sensitive constants`() {
        val converter = converter("case-sensitive-enum", CaseSensitiveEnum::class.java)
        val spec = SimpleType("case-sensitive-enum")

        assertThat(converter.assertType(spec, "KB")).isEqualTo(CaseSensitiveEnum.KB)
        assertThat(converter.assertType(spec, "kB")).isEqualTo(CaseSensitiveEnum.kB)
        assertThatThrownBy { converter.assertType(spec, "Kb") }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
    }

    @Test
    fun `V03 typed records restore registered enum collections date instant and null`() {
        val converter = converter("trusted-enum", TrustedEnum::class.java)
        val mapping = JvmTypeMapping(
            mutableListOf(
                TypeRecordEntry("trusted-enum", "enum"),
                TypeRecordEntry(
                    requireNotNull(Collections.singletonList("value")::class.java.canonicalName),
                    "list",
                ),
                TypeRecordEntry(
                    requireNotNull(Collections.singleton("value")::class.java.canonicalName),
                    "set",
                ),
                TypeRecordEntry(Instant::class.java.name, "instant"),
            )
        )
        val instant = Instant.parse("2026-09-10T08:15:30Z")
        val records = TypedRecords(
            mapping,
            linkedMapOf<String, Any?>(
                "list" to listOf("FIRST"),
                "set" to listOf("SECOND"),
                "instant" to Date.from(instant),
                "null" to null,
            ),
            linkedMapOf(
                "list" to CollectionTypeRecord(
                    JvmTypeRecord(TypeReference("list")),
                    listOf(JvmTypeRecord(TypeReference("enum"))),
                ),
                "set" to CollectionTypeRecord(
                    JvmTypeRecord(TypeReference("set")),
                    listOf(JvmTypeRecord(TypeReference("enum"))),
                ),
                "instant" to JvmTypeRecord(TypeReference("instant")),
                "null" to de.lise.fluxflow.mongo.generic.record.NullTypeRecord(),
            ),
        )

        val result = records.toTypeSafeData(converter)

        assertThat(result["list"]).isEqualTo(listOf(TrustedEnum.FIRST))
        assertThat(result["set"]).isEqualTo(setOf(TrustedEnum.SECOND))
        assertThat(result["instant"]).isEqualTo(instant)
        assertThat(result["null"]).isNull()
    }

    @Test
    fun `V03 built in collection variants and null remain available without a registry`() {
        val singletonList = Collections.singletonList("value")
        val singletonSet = Collections.singleton("value")
        val listSpec = CollectionType(
            SimpleType(singletonList::class),
            listOf(SimpleType(String::class)),
        )
        val setSpec = CollectionType(
            SimpleType(singletonSet::class),
            listOf(SimpleType(String::class)),
        )

        assertThat(listSpec.assertType(listOf("value"))).isEqualTo(listOf("value"))
        assertThat(setSpec.assertType(listOf("value"))).isEqualTo(setOf("value"))
        assertThat(
            CollectionType(SimpleType(emptyList<Any>()::class), emptyList())
                .assertType(emptyList<Any>())
        ).isEqualTo(emptyList<Any>())
        assertThat(NullType().assertType(null)).isNull()
    }

    @Test
    fun `V03 legacy no arg conversion is built ins only`() {
        assertThat(SimpleType(String::class).assertType("safe")).isEqualTo("safe")

        assertThatThrownBy {
            SimpleType(TrustedEnum::class).assertType("FIRST")
        }.isExactlyInstanceOf(UnknownTypeException::class.java)
            .hasMessageContaining(requireNotNull(TrustedEnum::class.java.canonicalName))
    }

    @Test
    fun `V04 unknown value type fails with its exact role and key`() {
        val converter = ValueTypeConverter.builtInsOnly()

        val failure = runCatching {
            converter.assertType(SimpleType("unknown.value.Type"), "payload")
        }.exceptionOrNull()

        assertThat(failure).isExactlyInstanceOf(UnknownTypeException::class.java)
        assertThat((failure as UnknownTypeException).role).isEqualTo(TypeRole.VALUE)
        assertThat(failure.key).isEqualTo("unknown.value.Type")
    }

    @Test
    fun `V04 missing and duplicate JVM type references fail deterministically`() {
        val missing = TypedRecords(
            JvmTypeMapping(),
            mapOf("payload" to "safe"),
            mapOf("payload" to JvmTypeRecord(TypeReference("missing"))),
        )
        val duplicate = TypedRecords(
            JvmTypeMapping(
                mutableListOf(
                    TypeRecordEntry(String::class.java.name, "duplicate"),
                    TypeRecordEntry(Int::class.javaObjectType.name, "duplicate"),
                )
            ),
            mapOf("payload" to "safe"),
            mapOf("payload" to JvmTypeRecord(TypeReference("duplicate"))),
        )

        assertThatThrownBy { missing.toTypeSafeData() }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("missing")
        assertThatThrownBy { duplicate.toTypeSafeData() }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("duplicate")
    }

    @Test
    fun `V04 record keys and collection lengths must match their values`() {
        val mismatchedKeys = TypedRecords(
            JvmTypeMapping(),
            mapOf("value-only" to "safe"),
            mapOf("type-only" to de.lise.fluxflow.mongo.generic.record.NullTypeRecord()),
        )
        val mismatchedCollection = CollectionType(
            SimpleType(List::class),
            listOf(SimpleType(String::class)),
        )

        assertThatThrownBy { mismatchedKeys.toTypeSafeData() }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("missing types=[value-only]")
            .hasMessageContaining("missing values=[type-only]")
        assertThatThrownBy {
            mapOf("type-only" to SimpleType(String::class))
                .withData(mapOf("value-only" to "safe"))
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("missing types=[value-only]")
            .hasMessageContaining("missing values=[type-only]")
        assertThatThrownBy { mismatchedCollection.assertType(emptyList<Any>()) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("sizes differ")
    }

    @Test
    fun `V04 cyclic and deep record graphs fail before unbounded recursion`() {
        val mapping = JvmTypeMapping(
            mutableListOf(TypeRecordEntry(List::class.java.name, "list"))
        )
        val children = mutableListOf<TypeRecord>()
        val cycle = CollectionTypeRecord(JvmTypeRecord(TypeReference("list")), children)
        children += cycle
        var deep: TypeRecord = JvmTypeRecord(TypeReference("list"))
        repeat(8) {
            deep = CollectionTypeRecord(JvmTypeRecord(TypeReference("list")), listOf(deep))
        }

        assertThatThrownBy { cycle.toTypeSpec(mapping) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("Cyclic")
        assertThatThrownBy {
            ValueTypeConverter(emptyRegistry(), maxDepth = 4).toTypeSafeData(
                TypedRecords(mapping, mapOf("payload" to emptyList<Any>()), mapOf("payload" to deep))
            )
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("maximum depth")
    }

    @Test
    fun `V04 wide type graphs respect the node limit`() {
        val converter = ValueTypeConverter(emptyRegistry(), maxNodes = 3)
        val spec = CollectionType(
            SimpleType(List::class),
            listOf(
                SimpleType(String::class),
                SimpleType(String::class),
                SimpleType(String::class),
            ),
        )

        assertThatThrownBy { converter.assertType(spec, listOf("a", "b", "c")) }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("maximum node count")
    }

    @Test
    fun `V04 a logical value key does not authorize implicit class-name keys`() {
        val converter = converter("trusted-enum", TrustedEnum::class.java)

        assertThatThrownBy {
            converter.assertType(SimpleType(TrustedEnum::class.java.name), "FIRST")
        }.isExactlyInstanceOf(UnknownTypeException::class.java)
        assertThatThrownBy {
            converter.assertType(
                SimpleType(requireNotNull(TrustedEnum::class.java.canonicalName)),
                "FIRST",
            )
        }.isExactlyInstanceOf(UnknownTypeException::class.java)
    }

    @Test
    fun `V04 incompatible values and unsupported records never pass through raw`() {
        assertThatThrownBy { SimpleType(Int::class).assertType("not-an-int") }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("not compatible")
        assertThatThrownBy { NullType().assertType("not-null") }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("Expected null")

        val unsupported = object : TypeRecord {
            override fun toTypeSpec(context: de.lise.fluxflow.mongo.generic.record.RecordContext) =
                throw AssertionError("Untrusted record implementation must not control decoding")
        }
        val records = TypedRecords(
            JvmTypeMapping(),
            mapOf("payload" to "safe"),
            mapOf("payload" to unsupported),
        )
        assertThatThrownBy { records.toTypeSafeData() }
            .isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("Unsupported type record")
    }

    @Test
    fun `V04 enums nested in untyped maps are rejected instead of losing type information`() {
        val converter = converter("trusted-enum", TrustedEnum::class.java)

        assertThatThrownBy {
            converter.assertType(
                SimpleType(LinkedHashMap::class),
                linkedMapOf("state" to TrustedEnum.FIRST),
            )
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("Enum values inside maps")
            .hasMessageContaining("value[state]")
    }

    @Test
    fun `V04 untyped map inspection respects cycle depth and node limits`() {
        val mapType = SimpleType(LinkedHashMap::class)
        val cycle = linkedMapOf<String, Any?>()
        cycle["self"] = cycle

        assertThatThrownBy {
            ValueTypeConverter(emptyRegistry()).assertType(mapType, cycle)
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("Cyclic untyped map value")
        assertThatThrownBy {
            ValueTypeConverter(emptyRegistry(), maxDepth = 2).assertType(
                mapType,
                linkedMapOf("nested" to linkedMapOf("value" to "safe")),
            )
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("maximum depth")
        assertThatThrownBy {
            ValueTypeConverter(emptyRegistry(), maxNodes = 2).assertType(
                mapType,
                linkedMapOf("first" to "safe", "second" to "safe"),
            )
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("maximum node count")
    }

    @Test
    fun `V04 registered custom container aliases require actual instances`() {
        val converter = ValueTypeConverter(
            registry(
                valueEntry("custom-map", TrustedMap::class.java),
                valueEntry("custom-list", TrustedList::class.java),
                valueEntry("custom-set", TrustedSet::class.java),
            )
        )

        assertThatThrownBy {
            converter.assertType(SimpleType("custom-map"), linkedMapOf("value" to "safe"))
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("not compatible")
        assertThatThrownBy {
            converter.assertType(SimpleType("custom-list"), listOf("safe"))
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("not compatible")
        assertThatThrownBy {
            converter.assertType(SimpleType("custom-set"), setOf("safe"))
        }.isExactlyInstanceOf(ValueTypeConversionException::class.java)
            .hasMessageContaining("not compatible")

        val customMap = TrustedMap().apply { put("value", "safe") }
        val customList = TrustedList().apply { add("safe") }
        val customSet = TrustedSet().apply { add("safe") }
        assertThat(converter.assertType(SimpleType("custom-map"), customMap))
            .isSameAs(customMap)
        assertThat(converter.assertType(SimpleType("custom-list"), customList))
            .isSameAs(customList)
        assertThat(converter.assertType(SimpleType("custom-set"), customSet))
            .isSameAs(customSet)
    }

    @Test
    fun `V04 value aliases conflicting with built ins fail during construction`() {
        val registry = registry(
            TypeManifestEntry(
                TypeRole.VALUE,
                String::class.java.name,
                TrustedEnum::class.java.name,
                "conflict fixture",
            )
        )

        assertThatThrownBy { ValueTypeConverter(registry) }
            .isExactlyInstanceOf(TypeManifestException::class.java)
            .hasMessageContaining(String::class.java.name)
    }

    @Test
    fun `V05 concurrent application contexts keep their value registries isolated`() {
        val firstContext = valueContext("context-enum", FirstContextEnum::class.java)
        val secondContext = valueContext("context-enum", SecondContextEnum::class.java)
        val first = firstContext.getBean(ValueTypeConverter::class.java)
        val second = secondContext.getBean(ValueTypeConverter::class.java)
        val start = CountDownLatch(1)
        val failures = ConcurrentLinkedQueue<Throwable>()
        val executor = Executors.newFixedThreadPool(8)
        val futures = (0 until 8).map { worker ->
            executor.submit {
                start.await()
                repeat(100) {
                    try {
                        val converter = if (worker % 2 == 0) first else second
                        val expected = if (worker % 2 == 0) {
                            FirstContextEnum.ONLY
                        } else {
                            SecondContextEnum.ONLY
                        }
                        assertThat(converter.assertType(SimpleType("context-enum"), "ONLY"))
                            .isEqualTo(expected)
                    } catch (failure: Throwable) {
                        failures += failure
                    }
                }
            }
        }

        try {
            start.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
            firstContext.close()
            secondContext.close()
        }

        assertThat(failures).isEmpty()
        assertThatThrownBy {
            first.assertType(SimpleType(SecondContextEnum::class), "ONLY")
        }.isExactlyInstanceOf(UnknownTypeException::class.java)
        assertThatThrownBy {
            second.assertType(SimpleType(FirstContextEnum::class), "ONLY")
        }.isExactlyInstanceOf(UnknownTypeException::class.java)
    }

    private fun converter(key: String, type: Class<out Enum<*>>): ValueTypeConverter =
        ValueTypeConverter(
            registry(valueEntry(key, type))
        )

    private fun valueEntry(
        key: String,
        type: Class<*>,
    ): TypeManifestEntry = TypeManifestEntry(TypeRole.VALUE, key, type.name, "value test")

    private fun valueContext(
        key: String,
        type: Class<out Enum<*>>,
    ): GenericApplicationContext = GenericApplicationContext().apply {
        val typeRegistry = registry(
            TypeManifestEntry(TypeRole.VALUE, key, type.name, "context value test")
        )
        beanFactory.registerSingleton("typeRegistry", typeRegistry)
        beanFactory.registerSingleton("valueTypeConverter", ValueTypeConverter(typeRegistry))
        refresh()
    }

    private fun emptyRegistry(): TypeRegistry = registry()

    private fun registry(vararg entries: TypeManifestEntry): TypeRegistry =
        TypeRegistry.create(javaClass.classLoader, entries.toList())

    private class CountingEntries(private val backing: MutableList<TypeRecordEntry>) : AbstractMutableList<TypeRecordEntry>() {
        var reads = 0
            private set
        override val size: Int get() = backing.size
        override fun get(index: Int): TypeRecordEntry = backing[index].also { reads++ }
        override fun add(index: Int, element: TypeRecordEntry) = backing.add(index, element)
        override fun removeAt(index: Int): TypeRecordEntry = backing.removeAt(index)
        override fun set(index: Int, element: TypeRecordEntry): TypeRecordEntry = backing.set(index, element)
    }

    private enum class TrustedEnum { FIRST, SECOND }
    private enum class JumboEnum {
        E00, E01, E02, E03, E04, E05, E06, E07, E08, E09,
        E10, E11, E12, E13, E14, E15, E16, E17, E18, E19,
        E20, E21, E22, E23, E24, E25, E26, E27, E28, E29,
        E30, E31, E32, E33, E34, E35, E36, E37, E38, E39,
        E40, E41, E42, E43, E44, E45, E46, E47, E48, E49,
        E50, E51, E52, E53, E54, E55, E56, E57, E58, E59,
        E60, E61, E62, E63, E64,
    }
    private enum class CaseSensitiveEnum { KB, kB }
    private enum class FirstContextEnum { ONLY }
    private enum class SecondContextEnum { ONLY }
    private class TrustedMap : LinkedHashMap<String, Any?>()
    private class TrustedDocument : org.bson.Document()
    private class TrustedList : ArrayList<Any?>()
    private class TrustedSet : LinkedHashSet<Any?>()
}
