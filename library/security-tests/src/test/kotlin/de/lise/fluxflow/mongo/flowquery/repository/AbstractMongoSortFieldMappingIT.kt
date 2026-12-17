package de.lise.fluxflow.mongo.flowquery.repository

import de.fluxflow.flowquery.query.FlowQuery
import de.fluxflow.flowquery.query.sorting.Sort.Companion.asc
import de.fluxflow.flowquery.query.sorting.Sort.Companion.desc
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.annotation.Id
import org.springframework.data.mapping.model.SnakeCaseFieldNamingStrategy
import org.springframework.data.mongodb.core.MongoTemplate
import org.springframework.data.mongodb.core.convert.MappingMongoConverter
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver
import org.springframework.data.mongodb.core.mapping.Field
import org.springframework.data.mongodb.core.mapping.MongoMappingContext
import org.springframework.data.mongodb.core.query.Query
import kotlin.reflect.KClass

/**
 * Regression contract shared by both Spring Boot lines: sort keys must resolve to the field names
 * of the template's mapping, exactly like filters do.
 *
 * Documents are inserted so that their `_id` order contradicts every asserted order. A sort key that
 * misses the stored field therefore shows up as the `_id` tie-breaker order.
 */
abstract class AbstractMongoSortFieldMappingIT {
    @Autowired
    private lateinit var hostTemplate: MongoTemplate

    @Autowired
    internal lateinit var translator: MongoQueryTranslator

    /** Stores `sortRank` as `sort_rank`, which reflection on the Kotlin property cannot know. */
    private val template: MongoTemplate by lazy {
        val context = MongoMappingContext().apply {
            setFieldNamingStrategy(SnakeCaseFieldNamingStrategy())
            afterPropertiesSet()
        }
        val converter = MappingMongoConverter(NoOpDbRefResolver.INSTANCE, context).apply { afterPropertiesSet() }
        MongoTemplate(hostTemplate.mongoDatabaseFactory, converter)
    }

    @BeforeEach
    fun setupDocuments() {
        template.findAllAndRemove(Query(), RankedDocument::class.java)
        template.findAllAndRemove(Query(), KeyedDocument::class.java)
        template.insertAll(
            listOf("a" to 3, "b" to 1, "c" to 2, "d" to 4).map { (id, rank) ->
                RankedDocument(id, rank, RankedDetails(rank))
            }
        )
        template.insertAll(listOf("a", "b", "c").map { KeyedDocument(it) })
        template.findAllAndRemove(Query(), AliasedDocument::class.java)
        template.insertAll(listOf(AliasedDocument("a", priority = 2, score = 1), AliasedDocument("b", priority = 1, score = 2)))
    }

    @Test
    fun `sorting should use the field naming strategy of the template`() {
        val repo = repository(RankedDocument::class)
        val query = FlowQuery.of<RankedDocument>()
            .where { get(RankedDocument::sortRank).isLessThan(4) }
            .sort { get(RankedDocument::sortRank).asc() }

        val pages = (0..1).map { repo.find(query.paged(it, 2)) }

        assertThat(pages.flatMap { it.items }.map { it.sortRank }).containsExactly(1, 2, 3)
        assertThat(pages.map { it.totalItems }).containsOnly(3L)
    }

    @Test
    fun `sorting on a nested path should use the field naming strategy of the template`() {
        val result = repository(RankedDocument::class).find {
            sort { get(RankedDocument::details).get(RankedDetails::sortRank).desc() }
        }

        assertThat(result.items.map { it.sortRank }).containsExactly(4, 3, 2, 1)
    }

    @Test
    fun `sorting on an id property that is not named id should keep the requested direction`() {
        val result = repository(KeyedDocument::class).find {
            sort { get(KeyedDocument::key).desc() }
        }

        assertThat(result.items.map { it.key }).containsExactly("c", "b", "a")
    }

    @Test
    fun `sorting should apply a field alias only once`() {
        // `priority` is stored as `score`, which is also the name of another property.
        val result = repository(AliasedDocument::class).find {
            sort { get(AliasedDocument::priority).asc() }
        }

        assertThat(result.items.map { it.priority }).containsExactly(1, 2)
    }

    @Test
    fun `sorting after a projection should keep working`() {
        val result = repository(RankedDocument::class).find(
            RankedDetails::class.java,
            FlowQuery.of<RankedDocument>()
                .project { get(RankedDocument::details) }
                .sort { get(RankedDetails::rank).desc() },
        )

        assertThat(result.map { it.rank }).containsExactly(4, 3, 2, 1)
    }

    private fun <T : Any> repository(type: KClass<T>) = MongoFlowQueryRepository(
        rootType = type.java,
        translator = translator,
        executor = MongoExecutor(template, type.java),
    )

    data class RankedDocument(val id: String, val sortRank: Int, val details: RankedDetails)

    data class RankedDetails(val sortRank: Int, val rank: Int = sortRank)

    data class KeyedDocument(@Id val key: String)

    data class AliasedDocument(
        val id: String,
        @Field("score") val priority: Int,
        @Field("points") val score: Int,
    )
}
