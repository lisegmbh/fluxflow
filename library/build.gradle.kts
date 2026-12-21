plugins {
    kotlin("jvm") version "2.5.0"
    id("org.jetbrains.dokka") version "2.3.1"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.vanniktech.maven.publish") version "0.37.0"
    id("fluxflow.publication-verification")
}

repositories {
    mavenCentral()
}

val projVersion = project.findProperty("projVersion")
    ?.let {
        it as String
    }?.let {
        when (it.startsWith("v")) {
            true -> it.substring(1)
            else -> it
        }
    }

val springBoot3Version = "3.5.7"
val springBoot4Version = "4.0.10"
val defaultProjectVersion = "0.4.0-SNAPSHOT-9"
val resolvedProjectVersion = projVersion ?: defaultProjectVersion

val intermediateProjectPaths = setOf(":core", ":springboot", ":springboot4")

version = resolvedProjectVersion
group = "de.lise.fluxflow"

subprojects {
    val subProject = this
    val springBootVersion = when {
        subProject.path.startsWith(":springboot4:") -> springBoot4Version
        else -> springBoot3Version
    }

    if (intermediateProjectPaths.contains(subProject.path)) {
        println("Intermediate sub project ${subProject.path} is skipped.")
        return@subprojects
    }

    apply(plugin = "org.jetbrains.kotlin.jvm")
    apply(plugin = "io.spring.dependency-management")
    apply(plugin = "com.vanniktech.maven.publish")
    apply(plugin = "org.jetbrains.dokka")

    group = "de.lise.fluxflow"
    version = resolvedProjectVersion
    
    repositories {
        mavenCentral()
    }

    java {
        sourceCompatibility = JavaVersion.VERSION_17
    }

    tasks.withType<Javadoc>().configureEach {
        // disable plain JavaDoc (fails with Kotlin sources)
        enabled = false
    }

    kotlin {
        jvmToolchain(17)
    }

    dependencyManagement {
        imports {
            mavenBom("org.springframework.boot:spring-boot-dependencies:$springBootVersion") {
                bomProperties(
                    mapOf("kotlin.version" to "2.5.0")
                )
            }
            if (subProject.path.startsWith(":springboot4:")) {
                mavenBom("org.springframework.security:spring-security-bom:7.2.0")
            }
        }
    }

    // The Dokka worker runs on the Kotlin stdlib embedded in Gradle. Keep the Spring
    // BOM from forcing a newer kotlin-reflect onto Dokka's tool classpath, which
    // fails with NoSuchMethodError as soon as kotlin.version is ahead of Gradle.
    configurations.matching { it.name.startsWith("dokka") }.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") {
                useVersion(embeddedKotlinVersion)
            }
        }
    }

    dependencies {
        // Test
        testImplementation("org.mockito.kotlin:mockito-kotlin:6.4.0")
        testImplementation("org.assertj:assertj-core:3.27.7")
        testImplementation("org.mockito:mockito-inline:5.2.0")

        testImplementation(platform("org.junit:junit-bom:6.1.3"))
        testImplementation("org.junit.jupiter:junit-jupiter")
        testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<Test> {
        useJUnitPlatform()
    }
    
    mavenPublishing {
        publishToMavenCentral()
        if (!providers.gradleProperty("skipSigning").isPresent) {
            signAllPublications()
        }

        val publishedArtifactId = when {
            subProject.path.startsWith(":springboot4:") -> "${subProject.name}-spring4"
            subProject.path.startsWith(":springboot:") -> "${subProject.name}-spring3"
            else -> subProject.name
        }

        coordinates(
            subProject.group.toString(),
            publishedArtifactId,
            subProject.version.toString()
        )

        pom {
            name.set(subProject.name)
            description.set(
                subProject.description
                    ?: "A flexible workflow engine that helps to create and orchestrate business processes using domain code."
            )
            url.set("https://github.com/lisegmbh/fluxflow")
            licenses {
                license {
                    name.set("The Apache License, Version 2.0")
                    url.set("http://www.apache.org/licenses/LICENSE-2.0.txt")
                }
            }
            scm {
                connection.set("scm:git:git://github.com/lisegmbh/fluxflow.git")
                developerConnection.set("scm:git:ssh://github.com:lisegmbh/fluxflow.git")
                url.set("https://github.com/lisegmbh/fluxflow")
            }
            developers {
                developer {
                    id.set("bobmazy")
                    name.set("Christian Scholz")
                    email.set("christian.scholz@lise.de")
                    organization.set("lise GmbH")
                    organizationUrl.set("https://lise.de")
                    url.set("https://github.com/bobmazy")
                }
                developer {
                    id.set("DerPipo")
                    name.set("Dominik Alexander")
                    email.set("dominik.alexander@lise.de")
                    organization.set("lise GmbH")
                    organizationUrl.set("https://lise.de")
                    url.set("https://github.com/DerPipo")
                }
                developer {
                    id.set("jagadish-singh-lise")
                    name.set("Jagadish Singh")
                    email.set("jagadish.singh@lise.de")
                    organization.set("lise GmbH")
                    organizationUrl.set("https://lise.de")
                    url.set("https://github.com/jagadish-singh-lise")
                }
                developer {
                    id.set("masinger")
                    name.set("Marcel Singer")
                    email.set("marcel.singer@live.de")
                    organization.set("lise Gmbh")
                    organizationUrl.set("https://lise.de")
                    url.set("https://github.com/masinger")
                }
            }
        }

    }
    publishing {
        repositories {
            maven {
                name = "snapshot"
                url = uri("https://repository.cloud.lise.de/repository/autobahn-maven/")
                credentials(PasswordCredentials::class)
            }
        }
    }
}

// The publishing plugin is only applied to the root project to make its typed
// accessors available within the subprojects block. The root project itself
// must never publish (it would surface as an empty "de.lise.fluxflow:fluxflow").
tasks.withType<AbstractPublishToMaven>().configureEach {
    enabled = false
}
