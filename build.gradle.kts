import org.testcontainers.postgresql.PostgreSQLContainer
import org.flywaydb.core.Flyway
import org.jooq.meta.jaxb.MatcherTransformType
import org.testcontainers.DockerClientFactory

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ktor)
    alias(libs.plugins.kotlin.plugin.serialization)
    alias(libs.plugins.jooq.codegen.gradle)
}

group = "dev.xyze.lychee"
version = "1.4.4"

tasks.test {
    useJUnitPlatform()

    testLogging {
        showStandardStreams = true
    }
}

val embedVersion = tasks.register("embedVersion") {
    inputs.property("version", project.version.toString())

    description = "Embeds the current lychee version into resources"

    val outputDir = layout.buildDirectory.dir("generated/resources/version")
    outputs.dir(outputDir)

    val versionProvider = project.provider { project.version.toString() }

    doLast {
        val propertiesFile = outputDir.get().file("version.properties").asFile
        propertiesFile.parentFile.mkdirs()
        propertiesFile.writeText("version=${versionProvider.get()}\n")
    }
}

tasks.register("tc-start") {
    description = "Start testcontainer and perform migrations"

    // local db support for Docker build
    val codegenType = providers.environmentVariable("LYCHEE_CODEGEN_LOCAL_DB")
    val codegenUrl = providers.environmentVariable("LYCHEE_CODEGEN_LOCAL_DB_URL")
    val codegenUser = providers.environmentVariable("LYCHEE_CODEGEN_LOCAL_DB_USER")
    val codegenPassword =  providers.environmentVariable("LYCHEE_CODEGEN_LOCAL_DB_PASSWORD")

    doLast {
        val useLocalDb = codegenType.getOrElse("0") == "1"

        val url: String
        val username: String
        val password: String

        if (useLocalDb) {
            url = codegenUrl.getOrElse("jdbc:postgresql://localhost:5432/lychee")
            username = codegenUser.getOrElse("lychee")
            password = codegenPassword.getOrElse("lychee")
        } else {
            val db = PostgreSQLContainer("postgres:18-alpine")
            db.start()

            url = db.jdbcUrl
            username = db.username
            password = db.password

            System.setProperty("testcontainer.containerid", db.containerId)
            System.setProperty("testcontainer.imageName", db.dockerImageName)
        }

        System.setProperty("jooq.codegen.jdbc.url", url)
        System.setProperty("jooq.codegen.jdbc.username", username)
        System.setProperty("jooq.codegen.jdbc.password", password)

        Class.forName("org.postgresql.Driver")

        val flyway = Flyway.configure()
            .dataSource(url, username, password)
            .locations("filesystem:./src/main/resources/db/migration")
            .load()
        flyway.migrate()
    }
}

tasks.register("tc-stop") {
    description = "Stop running testcontainer instance"

    doLast {
        val containerId = System.getProperty("testcontainer.containerid")
            ?: return@doLast

        val imageName = System.getProperty("testcontainer.imageName")

        println("Stopping testcontainer $containerId - $imageName")
        DockerClientFactory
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

                        // citext creates these it seems
                        excludes = "public.regexp_matches|public.regexp_split_to_table"
                    }
                }
            }

            generate {
                isKotlinNotNullPojoAttributes = true
                isKotlinNotNullRecordAttributes = true
            }

            strategy {
                matchers {
                    enums {
                        enum_ {
                            // we have to specify a lot more data than we actually need
                            enumClass {
                                transform = MatcherTransformType.PASCAL
                                expression = "$0"
                            }
                            enumLiteral {
                                transform = MatcherTransformType.UPPER
                                expression = "$0"
                            }
                        }
                    }
                }
            }


            target {
                packageName = "org.jooq.lychee"
                directory = "${layout.buildDirectory.get()}/generated/sources/jooq/"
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

// at some point I should fix the whole dependency thing, but it's annoying
tasks.compileKotlin {
    mustRunAfter("jooqCodegen")
}

sourceSets {
    this.main {
        kotlin.srcDir("${layout.buildDirectory.get()}/generated/sources/jooq/")
        resources.srcDir(embedVersion)
    }
}

application {
    mainClass = "io.ktor.server.netty.EngineMain"

    val isDevelopment: Boolean = project.ext.has("development")
    applicationDefaultJvmArgs = listOf("-Dio.ktor.development=$isDevelopment")
}

tasks.shadowJar {
    mergeServiceFiles {
        include("META-INF/services/org.flywaydb.core.extensibility.Plugin")
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
    }
}

repositories {
    mavenCentral()
}

jib {
    from {
        image = "amazoncorretto:26-alpine"
        platforms {
            platform {
                architecture = "arm64"
                os = "linux"
            }
            platform {
                architecture = "amd64"
                os = "linux"
            }
        }
    }
    to {
        val appVersion = project.version.toString()
        val parts = appVersion.split(".")
        val major = parts.getOrNull(0)
        val minor = if (parts.size >= 2) "${parts[0]}.${parts[1]}" else null

        image = "ghcr.io/qimiko/lychee"
        tags = buildSet {
            add(appVersion)
            if (major != null) add(major)
            if (minor != null) add(minor)
            add("latest")
        }
        auth {
            username = providers.environmentVariable("JIB_USER").orNull
            password = providers.environmentVariable("JIB_TOKEN").orNull
        }
    }
    container {
        mainClass = "io.ktor.server.netty.EngineMain"
        ports = listOf("8080")
        volumes = listOf("/data")

        labels.put("org.opencontainers.image.source", "https://codeberg.org/qimiko/lychee")
        labels.put("org.opencontainers.image.description", "1.9 GDPS Backend")
        labels.put("org.opencontainers.image.licenses", "Apache-2.0")
    }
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
    implementation(libs.ktor.server.rate.limit)
    implementation(libs.ktor.server.metrics.micrometer)

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)

    implementation(libs.logback.classic)
    implementation(libs.jooq)
    implementation(libs.jooq.kotlin)
    implementation(libs.jooq.kotlin.coroutines)
    implementation(libs.jooq.postgres.extensions)
    implementation(libs.flyway.core)
    implementation(libs.flyway.database.postgresql)
    implementation(libs.hikaricp)
    implementation(libs.jcl.over.slf4j)
    implementation(libs.bouncycastle.crypto)
    implementation(libs.spring.security.crypto)
    implementation(libs.postgresql)
    implementation(libs.angus.mail)
    implementation(libs.micrometer.registry.prometheus)

    jooqCodegen(libs.postgresql)
    jooqCodegen(libs.jooq.postgres.extensions)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlin.test.junit5)
    testRuntimeOnly(libs.junit.platform.launcher)
}

buildscript {
    dependencies {
        classpath(libs.testcontainers.postgresql)
        classpath(libs.flyway.database.postgresql)
        classpath(libs.postgresql)
    }
}
