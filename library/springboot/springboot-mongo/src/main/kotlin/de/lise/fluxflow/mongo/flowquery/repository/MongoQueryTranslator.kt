package de.lise.fluxflow.mongo.flowquery.repository

import de.fluxflow.flowquery.query.*
import de.fluxflow.flowquery.query.sorting.SortDirection
import de.lise.fluxflow.mongo.flowquery.expression.compilation.MongoCompiler
import de.lise.fluxflow.mongo.flowquery.expression.compilation.token.*
import org.bson.Document
import org.slf4j.LoggerFactory
import org.springframework.data.mongodb.core.aggregation.Aggregation
import org.springframework.data.mongodb.core.aggregation.AggregationOperation
import org.springframework.data.mongodb.core.aggregation.AggregationOperationContext
import kotlin.reflect.typeOf

/**
 * Translates a [FlowQuery] into a MongoDB [Aggregation] pipeline.
 *
 * This class encapsulates all logic for mapping query operations such as filtering,
 * projection, sorting, and limiting into their Mongo aggregation counterparts.
 *
 * It does **not** execute queries — only builds the aggregation model that
 * [MongoFlowQueryRepository] can later execute.
 */
internal class MongoQueryTranslator(private val compiler: MongoCompiler) {

    private val logger = LoggerFactory.getLogger(MongoQueryTranslator::class.java)

    /**
     * Translates the given [query] into a MongoDB [Aggregation] instance.
     *
     * @param query the [FlowQuery] to translate
     * @return the resulting [Aggregation] pipeline
     */
    fun <TRoot, TResult> translate(query: FlowQuery<TRoot, TResult>): Aggregation {
        val operations = query.operations.flatMap { toAggregationOperation(it) }
        val aggregation = Aggregation.newAggregation(operations)

        if (logger.isTraceEnabled) {
            logger.trace(
                "Compiled FlowQuery to MongoDB aggregation pipeline: Original query:\n{}\n-> Result query:\n{}",
                query.toText(),
                aggregation.pipeline
            )
        }

        return aggregation
    }

    /**
     * Converts a single [QueryOperation] into one or more Mongo [AggregationOperation]s.
     */
    private fun toAggregationOperation(operation: QueryOperation): List<AggregationOperation> {
        return when (operation) {
            is FilterOperation -> compiler.compile(operation.predicate).result.let {
                listOf(toMatch(operation, it))
            }

            is ProjectionOperation -> compiler.compile(operation.projection).result.let {
                toProjection(operation, it)
            }

            is SortingOperation -> toSorting(operation)

            is LimitOperation -> listOf(Aggregation.limit(operation.amount))
        }
    }

    /**
     * Translates a [FilterOperation] into a Mongo `$match` stage.
     */
    private fun toMatch(operation: FilterOperation, token: MongoToken): AggregationOperation {
        return when (token) {
            is ExpressionToken -> MatchToken(token).toStage()
            is MatchToken -> token.toStage()
            is PropertyToken if token.property.returnType in listOf(typeOf<Boolean?>(), typeOf<Boolean>()) -> {
                MatchToken(
                    StatementOperationToken(token, "eq", ConstantToken(true))
                ).toStage()
            }

            else -> throw QueryExecutionException(
                "Cannot filter by '${operation.toText()}': expected expression or property, got ${token::class.simpleName}"
            )
        }
    }

    /**
     * Translates a [ProjectionOperation] into Mongo `$project` and `$replaceRoot` stages.
     */
    private fun toProjection(operation: ProjectionOperation, token: MongoToken): List<AggregationOperation> {
        return when (token) {
            is StatementToken -> listOf(
                ProjectToken("result", token).toStage(),
                Aggregation.replaceRoot("result")
            )

            else -> throw QueryExecutionException(
                "Cannot project by '${operation.toText()}': expected statement, got ${token::class.simpleName}"
            )
        }
    }

    /**
     * Translates a [SortingOperation] into a Mongo `$sort` stage.
     */
    private fun toSorting(operation: SortingOperation): List<AggregationOperation> {
        val sorts = operation.sorting.sorts.map { sort ->
            val sortKey = toSortKey(operation, compiler.compile(sort.expression).result)
            SortKey(
                statement = sortKey.toStatement(),
                propertyPath = propertyPath(sortKey),
                direction = when (sort.direction) {
                    SortDirection.Ascending -> 1
                    SortDirection.Descending -> -1
                },
            )
        }

        return listOf(SortStage(sorts))
    }

    /** The dot path of Kotlin property names, or `null` if [token] is not a plain property chain. */
    private fun propertyPath(token: StatementToken): String? {
        return when (token) {
            is RootToken -> ""
            is PropertyToken -> propertyPath(token.instance)?.let { parent ->
                if (parent.isEmpty()) token.property.name else "$parent.${token.property.name}"
            }

            else -> null
        }
    }

    /**
     * @param statement the field path derived from reflection, as used by every other stage
     * @param propertyPath the unresolved property path, if the sort key is a plain property chain
     */
    private class SortKey(val statement: String, val propertyPath: String?, val direction: Int)

    /**
     * A `$sort` stage whose keys are resolved by the aggregation context, so that they follow the
     * mapping of the executing template exactly like the keys of a `$match` stage do.
     *
     * The context resolves the original property path, never the [SortKey.statement]: that one may
     * already carry a `@Field` alias, which the context would read as a property name and map again.
     * Where the context has no mapping for the path, the statement is used as before.
     *
     * The unique `_id` tie-breaker is added after that resolution: only then is it known whether a
     * sort key already targets `_id` (e.g. an `@Id` property that is not named `id`).
     */
    private class SortStage(private val sorts: List<SortKey>) : AggregationOperation {
        override fun getOperator(): String = "\$sort"

        @Deprecated("Deprecated in AggregationOperation", ReplaceWith("toPipelineStages(context)"))
        override fun toDocument(context: AggregationOperationContext): Document {
            val sortSpec = Document()
            sorts.forEach { sort ->
                val mapped = sort.propertyPath
                    ?.let { context.getReference(it).raw }
                    ?.takeIf { it != sort.propertyPath }
                sortSpec[mapped ?: sort.statement] = sort.direction
            }
            sortSpec.putIfAbsent("_id", 1)
            return Document(operator, sortSpec)
        }

        override fun toPipelineStages(context: AggregationOperationContext): List<Document> {
            @Suppress("DEPRECATION")
            return listOf(toDocument(context))
        }
    }

    private fun toSortKey(operation: SortingOperation, token: MongoToken): StatementToken {
        return when (token) {
            is StatementToken -> token
            else -> throw QueryExecutionException(
                "Cannot sort by '${operation.toText()}': expected statement, got ${token::class.simpleName}"
            )
        }
    }
}
