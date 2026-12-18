package de.lise.fluxflow.mongo.flowquery.repository

import de.fluxflow.flowquery.query.FlowQuery
import de.fluxflow.flowquery.query.QueryConstraint
import de.fluxflow.flowquery.query.QueryExecutionException
import de.fluxflow.flowquery.query.sorting.Sort.Companion.asc
import de.lise.fluxflow.mongo.FluxFlowMongoQueryPipelineProvider
import de.lise.fluxflow.mongo.continuation.history.ContinuationRecordDocument
import de.lise.fluxflow.mongo.job.JobDocument
import de.lise.fluxflow.mongo.migration.MigrationDocument
import de.lise.fluxflow.mongo.step.StepDocument
import de.lise.fluxflow.mongo.step.definition.StepDefinitionDocument
import de.lise.fluxflow.mongo.workflow.WorkflowDocument
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.bson.Document
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.data.mongodb.MongoDatabaseFactory
import org.springframework.data.mongodb.core.MongoTemplate
import org.springframework.data.mongodb.core.aggregation.Aggregation
import org.springframework.data.mongodb.core.aggregation.AggregationOperation
import org.springframework.data.mongodb.core.convert.MongoConverter
import org.springframework.data.mongodb.core.query.Query
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Contract for [MongoFlowQueryRepositoryFactory], shared by both Spring Boot lines.
 *
 * An application obtains the factory bean and creates a FlowQuery repository for its own document
 * type. [NoteDocument] is such a type: it is unknown to FluxFlow and lives in its own collection.
 *
 * Concrete subclasses must add [MongoFlowQueryRepositoryFactoryTestConfiguration] to their `@SpringBootTest` classes.
 */
abstract class AbstractMongoFlowQueryRepositoryFactoryIT {
    @Autowired
    private lateinit var factory: MongoFlowQueryRepositoryFactory

    @Autowired
    private lateinit var hostTemplate: RecordingHostMongoTemplate

    @Autowired
    private lateinit var provider: UnarchivedNotesPipelineProvider

    private val notes: MongoFlowQueryRepository<NoteDocument> by lazy { factory.create(NoteDocument::class) }

    @BeforeEach
    fun setupDocuments() {
        hostTemplate.findAllAndRemove(Query(), NoteDocument::class.java)
        hostTemplate.findAllAndRemove(Query(), ForeignNoteDocument::class.java)
        // Inserted out of order, so ordered expectations depend on the explicit sorting.
        hostTemplate.insertAll(
            listOf(
                NoteDocument("n1", "Charlie", 3, false, NoteDetails("charlie")),
                NoteDocument("n2", "Alpha", 1, false, NoteDetails("alpha")),
                NoteDocument("n3", "Echo", 5, true, NoteDetails("echo")),
                NoteDocument("n4", "Bravo", 2, false, NoteDetails("bravo")),
                NoteDocument("n5", "Delta", 4, false, NoteDetails("delta")),
            )
        )
        // Same shape, different collection: must never show up in a notes query.
        hostTemplate.insert(ForeignNoteDocument("f1", "Foreign", 9, false, NoteDetails("foreign")))
    }

    @Test
    fun `created repository filters sorts and pages an application defined document type`() {
        // Act
        val pages = (0..2).map { index ->
            notes.find {
                where { get(NoteDocument::priority).isGreaterThan(1) }
                    .sort { get(NoteDocument::title).asc() }
                    .paged(index, 3)
            }
        }

        // Assert
        assertThat(pages.map { page -> page.items.map { it.title } }).containsExactly(
            listOf("Bravo", "Charlie", "Delta"),
            listOf("Echo"),
            emptyList(),
        )
        assertThat(pages.map { it.totalItems }).containsOnly(4L)
        assertThat(pages.map { it.totalPages }).containsOnly(2)
    }

    @Test
    fun `created repository projects to a result type`() {
        // Act
        val result = notes.find(
            NoteDetails::class.java,
            FlowQuery.of<NoteDocument>()
                .where { get(NoteDocument::archived) }
                .project { get(NoteDocument::details) },
        )

        // Assert
        assertThat(result).containsExactly(NoteDetails("echo"))
    }

    @Test
    fun `created repository supports first and single lookups including their failure cases`() {
        // Arrange
        val one = FlowQuery.of<NoteDocument>().where { get(NoteDocument::title).isEqual("Bravo") }
        val many = FlowQuery.of<NoteDocument>().sort { get(NoteDocument::title).asc() }
        val none = FlowQuery.of<NoteDocument>().where { get(NoteDocument::title).isEqual("Zulu") }

        // Act & Assert
        assertThat(notes.findFirst(many).title).isEqualTo("Alpha")
        assertThat(notes.findFirstOrNull(many)?.title).isEqualTo("Alpha")
        assertThat(notes.findFirstOrNull(none)).isNull()
        assertThatThrownBy { notes.findFirst(none) }.isInstanceOf(QueryExecutionException::class.java)

        assertThat(notes.findSingle(one).id).isEqualTo("n4")
        assertThat(notes.findSingleOrNull(one)?.id).isEqualTo("n4")
        assertThat(notes.findSingleOrNull(none)).isNull()
        assertThat(notes.findSingleOrNull(many)).isNull()
        assertThatThrownBy { notes.findSingle(none) }.isInstanceOf(QueryExecutionException::class.java)
        assertThatThrownBy { notes.findSingle(many) }.isInstanceOf(QueryExecutionException::class.java)
    }

    @Test
    fun `created repository reads only the collection mapped for the root type`() {
        // Act
        val unfiltered = notes.find(FlowQuery.of<NoteDocument>())
        val filtered = notes.find { where { get(NoteDocument::priority).isGreaterThan(0) } }

        // Assert
        assertThat(hostTemplate.getCollection("notes").countDocuments()).isEqualTo(5)
        assertThat(hostTemplate.getCollection("foreignNotes").countDocuments()).isEqualTo(1)
        assertThat(unfiltered.items.map { it.id }).containsExactlyInAnyOrder("n1", "n2", "n3", "n4", "n5")
        assertThat(unfiltered.totalItems).isEqualTo(5L)
        assertThat(filtered.items.map { it.id }).containsExactlyInAnyOrder("n1", "n2", "n3", "n4", "n5")
    }

    @Test
    fun `constrained view restricts results and paged totals through the pipeline provider beans`() {
        // Act
        val pages = (0..1).map { index ->
            notes.withConstraint(UnarchivedNotesOnly).find { sort { get(NoteDocument::title).asc() }.paged(index, 3) }
        }

        // Assert
        assertThat(pages.map { page -> page.items.map { it.title } }).containsExactly(
            listOf("Alpha", "Bravo", "Charlie"),
            listOf("Delta"),
        )
        assertThat(pages.map { it.totalItems }).containsOnly(4L)
        assertThat(pages.map { it.totalPages }).containsOnly(2)
    }

    @Test
    fun `calls without a constraint do not consult pipeline providers`() {
        // Arrange
        val callsBefore = provider.calls.get()

        // Act
        val all = notes.find(FlowQuery.of<NoteDocument>())
        val first = notes.findFirst(FlowQuery.of<NoteDocument>().where { get(NoteDocument::archived) })

        // Assert
        assertThat(all.items).hasSize(5)
        assertThat(first.title).isEqualTo("Echo")
        assertThat(provider.calls.get()).isEqualTo(callsBefore)
    }

    @Test
    fun `a constraint that no pipeline provider accepts fails the execution`() {
        // Act & Assert
        assertThatThrownBy { notes.withConstraint(UnsupportedRestriction).find(FlowQuery.of<NoteDocument>()) }
            .isInstanceOf(QueryExecutionException::class.java)
    }

    @Test
    fun `factory rejects FluxFlow document types before any query can run`() {
        // Arrange
        val fluxFlowRootTypes = listOf(
            WorkflowDocument::class,
            StepDocument::class,
            JobDocument::class,
            ContinuationRecordDocument::class,
            StepDefinitionDocument::class,
            MigrationDocument::class,
        )
        hostTemplate.resolvedTypes.clear()

        // Act & Assert
        fluxFlowRootTypes.forEach { type ->
            assertThatThrownBy { factory.create(type) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining(type.java.name)
        }
        assertThat(hostTemplate.resolvedTypes).isEmpty()
    }

    @Test
    fun `factory bean executes on the host MongoTemplate`() {
        // Arrange
        hostTemplate.resolvedTypes.clear()

        // Act
        notes.find(FlowQuery.of<NoteDocument>())
        val afterPlainQuery = hostTemplate.resolvedTypes.toList()
        hostTemplate.resolvedTypes.clear()
        notes.find { where { get(NoteDocument::priority).isGreaterThan(1) } }
        val afterAggregation = hostTemplate.resolvedTypes.toList()

        // Assert
        assertThat(afterPlainQuery).contains(NoteDocument::class.java)
        assertThat(afterAggregation).contains(NoteDocument::class.java)
    }

    private object UnsupportedRestriction : QueryConstraint

    @org.springframework.data.mongodb.core.mapping.Document(collection = "notes")
    data class NoteDocument(
        val id: String,
        val title: String,
        val priority: Int,
        val archived: Boolean,
        val details: NoteDetails,
    )

    @org.springframework.data.mongodb.core.mapping.Document(collection = "foreignNotes")
    data class ForeignNoteDocument(
        val id: String,
        val title: String,
        val priority: Int,
        val archived: Boolean,
        val details: NoteDetails,
    )

    data class NoteDetails(val label: String)
}

/** Constraint accepted only by [UnarchivedNotesPipelineProvider]. */
object UnarchivedNotesOnly : QueryConstraint

private val unarchivedOnly = listOf(Aggregation.stage(Document("\$match", Document("archived", false))))

/**
 * Host template that records every entity type whose collection it resolves. FluxFlow's internal
 * template is a different instance, so a recorded type proves that the host template executed the query.
 */
class RecordingHostMongoTemplate(
    databaseFactory: MongoDatabaseFactory,
    converter: MongoConverter,
) : MongoTemplate(databaseFactory, converter) {
    val resolvedTypes = CopyOnWriteArrayList<Class<*>>()

    override fun getCollectionName(entityClass: Class<*>): String {
        resolvedTypes += entityClass
        return super.getCollectionName(entityClass)
    }
}

@TestConfiguration
open class MongoFlowQueryRepositoryFactoryTestConfiguration {
    /** Replaces Boot's auto-configured host template, which backs off for an existing MongoOperations bean. */
    @Bean
    open fun mongoTemplate(
        databaseFactory: MongoDatabaseFactory,
        converter: MongoConverter,
    ): RecordingHostMongoTemplate = RecordingHostMongoTemplate(databaseFactory, converter)

    @Bean
    open fun unarchivedNotesPipelineProvider(): UnarchivedNotesPipelineProvider = UnarchivedNotesPipelineProvider()
}

/** Accepts only [UnarchivedNotesOnly] on notes and counts how often it is consulted. */
class UnarchivedNotesPipelineProvider : FluxFlowMongoQueryPipelineProvider {
    val calls = AtomicInteger()

    override fun stages(rootType: Class<*>, constraint: QueryConstraint): List<AggregationOperation>? {
        calls.incrementAndGet()
        return unarchivedOnly.takeIf {
            constraint === UnarchivedNotesOnly &&
                rootType == AbstractMongoFlowQueryRepositoryFactoryIT.NoteDocument::class.java
        }
    }
}
