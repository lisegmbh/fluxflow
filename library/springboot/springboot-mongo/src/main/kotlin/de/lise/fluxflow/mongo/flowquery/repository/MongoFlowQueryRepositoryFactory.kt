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
     *
     * @throws IllegalArgumentException if [rootType] is one of FluxFlow's own document types.
     * Those are read through FluxFlow's guarded converter and must be queried through the FluxFlow services.
     */
    fun <T : Any> create(rootType: KClass<T>): MongoFlowQueryRepository<T>
}

internal class DefaultMongoFlowQueryRepositoryFactory(
    private val mongoTemplate: MongoTemplate,
    private val translator: MongoQueryTranslator,
    private val fluxFlowRootTypes: Set<Class<*>>,
    private val pipelineProviders: () -> List<FluxFlowMongoQueryPipelineProvider>,
) : MongoFlowQueryRepositoryFactory {
    override fun <T : Any> create(rootType: KClass<T>): MongoFlowQueryRepository<T> {
        // The application's template would bypass the guarded converter for these types.
        require(fluxFlowRootTypes.none { it.isAssignableFrom(rootType.java) }) {
            "${rootType.java.name} is a FluxFlow document type and cannot be queried through this factory"
        }
        return MongoFlowQueryRepository(
            rootType.java,
            translator,
            MongoExecutor(mongoTemplate, rootType.java),
            pipelineProviders,
        )
    }
}
