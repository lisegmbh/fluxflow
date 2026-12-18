package de.lise.fluxflow.mongo.flowquery.repository

import de.fluxflow.flowquery.query.FlowQuery
import de.fluxflow.flowquery.query.QueryConstraint
import de.lise.fluxflow.mongo.FluxFlowMongoAccess
import de.lise.fluxflow.mongo.FluxFlowMongoQueryPipelineProvider
import de.lise.fluxflow.mongo.FluxFlowMongoTypeAliases
import de.lise.fluxflow.mongo.MongoConfiguration
import de.lise.fluxflow.mongo.flowquery.expression.compilation.SubclassProvider
import java.util.function.Supplier
import org.assertj.core.api.Assertions.assertThat
import org.bson.Document
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.springframework.context.support.GenericApplicationContext
import org.springframework.core.Ordered
import org.springframework.data.mongodb.core.MongoTemplate
import org.springframework.data.mongodb.core.aggregation.Aggregation
import org.springframework.data.mongodb.core.aggregation.AggregationResults

/** Covers how the production bean method of [MongoConfiguration] resolves pipeline providers. */
class MongoFlowQueryRepositoryFactoryConfigurationTest {
    private object Restriction : QueryConstraint
    private class Note

    @Test
    fun `factory bean resolves provider beans in Spring order on every constrained execution`() {
        GenericApplicationContext().use { context ->
            // Arrange
            context.registerBean("later", FluxFlowMongoQueryPipelineProvider::class.java, Supplier { Provider(20) })
            context.refresh()
            val template = mock<MongoTemplate> {
                on { aggregate(any<Aggregation>(), eq(Note::class.java), eq(Note::class.java)) } doReturn
                    AggregationResults(emptyList<Note>(), Document())
            }
            val typeAliases = mock<FluxFlowMongoTypeAliases> { on { rootTypes } doReturn emptySet() }
            val access = mock<FluxFlowMongoAccess> {
                on { this.typeAliases } doReturn typeAliases
                on { typeKey } doReturn "_class"
            }
            val view = MongoConfiguration()
                .mongoFlowQueryRepositoryFactory(
                    template,
                    mock<SubclassProvider>(),
                    access,
                    context.getBeanProvider(FluxFlowMongoQueryPipelineProvider::class.java),
                )
                .create(Note::class)
                .withConstraint(Restriction)

            // Act: the same view runs twice, with a provider registered in between.
            view.find(FlowQuery.of<Note>())
            context.registerBean("earlier", FluxFlowMongoQueryPipelineProvider::class.java, Supplier { Provider(10) })
            view.find(FlowQuery.of<Note>())

            // Assert
            val pipelines = argumentCaptor<Aggregation>()
            verify(template, times(2)).aggregate(pipelines.capture(), eq(Note::class.java), eq(Note::class.java))
            assertThat(pipelines.firstValue.toPipeline(Aggregation.DEFAULT_CONTEXT)).containsExactly(
                Document("\$match", Document("order", 20)),
            )
            assertThat(pipelines.secondValue.toPipeline(Aggregation.DEFAULT_CONTEXT)).containsExactly(
                Document("\$match", Document("order", 10)),
                Document("\$match", Document("order", 20)),
            )
        }
    }

    private class Provider(private val sequence: Int) : FluxFlowMongoQueryPipelineProvider, Ordered {
        override fun getOrder() = sequence
        override fun stages(rootType: Class<*>, constraint: QueryConstraint) = listOf(
            Aggregation.stage(Document("\$match", Document("order", sequence)))
        )
    }
}
