import de.lise.fluxflow.gradle.SecurityTestRequirements

plugins {
    id("fluxflow.security-tests")
}

kotlin.sourceSets.named("main") {
    kotlin.srcDir("src/boot3/kotlin")
}

extensions.configure<SecurityTestRequirements>("securityTests") {
    requiredClasses.set(listOf(
        "de.lise.fluxflow.mongo.security.baseline.SecurityWitnessTest",
        "de.lise.fluxflow.mongo.security.baseline.ActivationBaselineTest",
        "de.lise.fluxflow.mongo.security.consumer.Boot3MongoConsumerContractIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoSecurityIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoHostTemplateIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoTemplateCustomizationIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoLegacyTypeMapsSnakeIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoLegacyTypeMapsPathIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoMappedFieldsIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoPathFieldsIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoNumericIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoBuiltinValuesIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoJavaTimeIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoIsoLocalDateIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoNativeJavaTimeIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoMigrationCopyIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoCustomTypeKeyIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoReconciliationIT",
        "de.lise.fluxflow.mongo.security.prototype.Boot3PrototypeMongoSecurityIT",
        "de.lise.fluxflow.mongo.security.prototype.Boot3PrototypeMongoHostTemplateIT",
        "de.lise.fluxflow.mongo.security.production.Boot3ProductionMongoTypeAuditIT",
        "de.lise.fluxflow.mongo.security.production.ValueTypeConverterSecurityTest",
        "de.lise.fluxflow.mongo.security.production.StepMongoConfigurationCompatibilityTest",
        "de.lise.fluxflow.mongo.security.production.ValueTypeConverterJavaCompatibilityTest",
    ))
}

kotlin.sourceSets.named("test") {
    kotlin.srcDir("../../security-tests/src/test/kotlin")
}
sourceSets.named("test") {
    java.srcDir("../../security-tests/src/test/java")
}

// Boot's dependency-management rules take precedence over a Gradle platform.
// Keep the Boot 3-compatible Testcontainers line, including its Docker API fix.
dependencyManagement {
    imports {
        mavenBom("org.testcontainers:testcontainers-bom:2.0.5")
    }
}

dependencies {
    implementation(kotlin("reflect"))

    implementation("org.springframework.data:spring-data-mongodb")
    implementation("org.springframework.boot:spring-boot-autoconfigure")

    implementation("org.mongodb:mongodb-driver-sync")


    implementation(project(":core:api"))
    implementation(project(":core:persistence"))
    implementation(project(":core:reflection"))
    implementation(project(":core:migration"))

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-mongodb")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:mongodb")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation(project(":core:engine"))
    testImplementation(project(":core:scheduling"))
    testImplementation(project(":core:stereotyped"))
    testImplementation(project(":core:validation"))
    testImplementation(project(":springboot:springboot"))
}

// Exercise host JSR-310 and native UTC codecs under a deterministic non-UTC process timezone.
tasks.withType<Test>().configureEach {
    systemProperty("user.timezone", "Europe/Berlin")
}
