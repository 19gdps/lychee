import org.testcontainers.postgresql.PostgreSQLContainer
import org.flywaydb.core.Flyway

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.kotlin.plugin.serialization)
    alias(libs.plugins.jooq.codegen.gradle)
}

group = "dev.xyze.lychee"
version = "0.0.1"

tasks.withType<Test> {
    this.testLogging {
        this.showStandardStreams = true
    }
}

tasks.register("tc-start") {
    doLast {
        val db = PostgreSQLContainer("postgres:18-alpine")
        db.start()

        System.setProperty("jooq.codegen.jdbc.url", db.getJdbcUrl())
        System.setProperty("jooq.codegen.jdbc.username", db.getUsername())
        System.setProperty("jooq.codegen.jdbc.password", db.getPassword())
        System.setProperty("testcontainer.containerid", db.getContainerId())
        System.setProperty("testcontainer.imageName", db.getDockerImageName())

        Class.forName("org.postgresql.Driver")

        val flyway = Flyway.configure()
            .dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword())
            .locations("filesystem:./src/main/resources/db/migration")
            .load()
        flyway.migrate()
    }
}

tasks.register("tc-stop") {
    doLast {
        val containerId = System.getProperty("testcontainer.containerid")
        val imageName = System.getProperty("testcontainer.imageName")

        println("Stopping testcontainer $containerId - $imageName")
        org.testcontainers.DockerClientFactory
            .instance()
            .client()
            .killContainerCmd(containerId)
    }
}

jooq {
    configuration {
        generator {
            name = "org.jooq.codegen.KotlinGenerator"

            database {
                name = "org.jooq.meta.postgres.PostgresDatabase"
                schemata {
                    // only count the schema we define tables in
                    schema {
                        inputSchema = "public"
                    }
                }
            }

            generate {
                isKotlinNotNullPojoAttributes = true
                isKotlinNotNullRecordAttributes = true
            }

            target {
                packageName = "org.jooq.lychee"
                directory = "${layout.buildDirectory.get()}/generated-sources/jooq/"
            }
        }
    }
}

tasks.named("jooqCodegen") {
    dependsOn("tc-start")
    finalizedBy("tc-stop")

    inputs.files(fileTree("src/main/resources/db/migration"))
            .withPropertyName("migrations")
            .withPathSensitivity(PathSensitivity.RELATIVE)
}

sourceSets {
    this.main {
        kotlin.srcDir("${layout.buildDirectory.get()}/generated-sources/jooq/")
    }
}

application {
    mainClass = "io.ktor.server.netty.EngineMain"

    val isDevelopment: Boolean = project.ext.has("development")
    applicationDefaultJvmArgs = listOf("-Dio.ktor.development=$isDevelopment")
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.host.common)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.server.double.receive)
    implementation(libs.ktor.server.forwarded.headers)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.config.yaml)
    implementation(libs.h2)
    implementation(libs.logback.classic)
    implementation(libs.jooq)
    implementation(libs.flyway.core)
    implementation(libs.flyway.database.postgresql)
    implementation(libs.hikaricp)
    implementation(libs.uuid.generator)
    implementation(libs.jcl.over.slf4j)
    implementation(libs.bouncycastle.crypto)
    implementation(libs.spring.security.crypto)
    implementation(libs.postgresql)

    jooqCodegen(libs.postgresql)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.kotlin.test.junit)
}

buildscript {
    dependencies {
        classpath(libs.testcontainers.postgresql)
        classpath(libs.flyway.database.postgresql)
        classpath(libs.postgresql)
    }
}
