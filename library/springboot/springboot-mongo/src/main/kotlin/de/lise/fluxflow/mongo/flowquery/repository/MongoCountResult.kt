package de.lise.fluxflow.mongo.flowquery.repository

import org.springframework.data.mongodb.core.mapping.Field

data class MongoCountResult(
    // The `$count` stage writes this exact name; a field naming strategy must not rename it on read.
    @Field("totalElements")
    val totalElements: Long
)
