package de.lise.fluxflow.mongo.flowquery.repository

import de.lise.fluxflow.mongo.IntegrationTestConfig
import de.lise.fluxflow.mongo.MongoConfiguration
import de.lise.fluxflow.mongo.MongoIntegrationTest
import org.springframework.boot.test.context.SpringBootTest

@MongoIntegrationTest
@SpringBootTest(
    properties = ["fluxflow.mongo.enabled=true"],
    classes = [IntegrationTestConfig::class, MongoConfiguration::class,
        MongoFlowQueryRepositoryFactoryTestConfiguration::class],
)
class Boot3MongoFlowQueryRepositoryFactoryIT : AbstractMongoFlowQueryRepositoryFactoryIT()
