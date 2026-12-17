package de.lise.fluxflow.mongo.flowquery.repository

import de.lise.fluxflow.mongo.FluxFlowMongoQueryPipelineProvider
import kotlin.reflect.KClass
import org.springframework.data.mongodb.core.MongoTemplate

/**
 * Creates FlowQuery repositories for application-defined MongoDB document types.
 *
 * FluxFlow registers one bean of this type. Repositories created by it execute on the
 * application's `MongoTemplate` and therefore use the application's own mapping and conversion.
 */
interface MongoFlowQueryRepositoryFactory {
    /**
     * Returns a repository that queries the collection Spring Data maps for [rootType].
     *
     * [MongoFlowQueryRepository.withConstraint] is supported and consults the application's
     * [FluxFlowMongoQueryPipelineProvider] beans, resolved on each constrained execution.
     */
    fun <T : Any> create(rootType: KClass<T>): MongoFlowQueryRepository<T>
}

internal class DefaultMongoFlowQueryRepositoryFactory(
    private val mongoTemplate: MongoTemplate,
    private val translator: MongoQueryTranslator,
    private val pipelineProviders: () -> List<FluxFlowMongoQueryPipelineProvider>,
) : MongoFlowQueryRepositoryFactory {
    override fun <T : Any> create(rootType: KClass<T>): MongoFlowQueryRepository<T> =
        MongoFlowQueryRepository(
            rootType.java,
            translator,
            MongoExecutor(mongoTemplate, rootType.java),
            pipelineProviders,
        )
}
