plugins {
    java
    `maven-publish`
    id("com.gradleup.shadow") version "8.3.5" apply false
}

allprojects {
    group = findProperty("group")?.toString() ?: "dev.nixoly.nixLib"
    version = findProperty("version")?.toString() ?: "1.0.0"

    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://repo.extendedclip.com/content/repositories/placeholderapi/")
        maven("https://repo.codemc.io/repository/maven-public/")
        maven("https://oss.sonatype.org/content/repositories/snapshots/")
        maven("https://maven.enginehub.org/repo/") {
            content {
                includeGroup("com.sk89q.worldguard")
                includeGroup("com.sk89q.worldedit")
            }
        }
        maven("https://jitpack.io") {
            content { includeGroup("com.github.MilkBowl") }
        }
    }
}

val publishedModules = setOf("api", "core", "folia")

val buildJdk = JavaLanguageVersion.of(maxOf(21, JavaVersion.current().majorVersion.toInt()))

subprojects {
    apply(plugin = "java")
    apply(plugin = "java-library")

    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(buildJdk)
        withSourcesJar()
    }

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release.set(17)
    }

    dependencies {
        val testImpl = configurations.getByName("testImplementation")
        val testRuntime = configurations.getByName("testRuntimeOnly")

        testImpl(platform("org.junit:junit-bom:5.10.2"))
        testImpl("org.junit.jupiter:junit-jupiter")
        testImpl("org.assertj:assertj-core:3.25.3")
        testRuntime("org.junit.platform:junit-platform-launcher")
    }

    tasks.withType<Test> {
        useJUnitPlatform()
        maxHeapSize = "2g"
        jvmArgs("-Duser.language=en", "-Duser.country=US", "-Dfile.encoding=UTF-8")

        testLogging {
            events("passed", "failed", "skipped")
            showStandardStreams = false
        }
    }

    if (name !in publishedModules) {
        return@subprojects
    }

    apply(plugin = "maven-publish")
    configure<PublishingExtension> {
        repositories {
            mavenLocal()
            val githubToken = System.getenv("GITHUB_TOKEN")
            if (!githubToken.isNullOrBlank()) {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/Nixoly/nixLib")
                    credentials {
                        username = System.getenv("GITHUB_ACTOR") ?: "github-actions[bot]"
                        password = githubToken
                    }
                }
            }
        }

        publications {
            create<MavenPublication>("maven") {
                from(components["java"])

                groupId = project.group.toString()
                artifactId = project.name
                version = project.version.toString()
            }
        }
    }
}

tasks.register("buildReleaseModules") {
    group = "nixlib"
    description = "Builds api, core, and folia jars for GitHub Release upload."
    dependsOn(
        ":api:jar",
        ":core:jar",
        ":folia:jar",
    )
}

tasks.register("publishAllToMavenLocal") {
    group = "nixlib"
    description = "Builds and publishes api, core, and folia to ~/.m2/repository."
    dependsOn(
        ":api:publishMavenPublicationToMavenLocal",
        ":core:publishMavenPublicationToMavenLocal",
        ":folia:publishMavenPublicationToMavenLocal",
    )
}

tasks.register("installLocal") {
    group = "nixlib"
    description = "Alias for publishAllToMavenLocal."
    dependsOn(tasks.named("publishAllToMavenLocal"))
}

tasks.register("printMavenCoordinates") {
    group = "nixlib"
    description = "Prints Maven coordinates for use in consumer build.gradle.kts files."
    doLast {
        val g = project.group
        val v = project.version
        listOf("api", "core", "folia").forEach { module ->
            println("$g:$module:$v")
        }
        println("Publish: ./gradlew publishAllToMavenLocal")
        println("Consumer repositories { mavenLocal() }")
        println("Consumer dependencies { implementation(\"$g:api:$v\") ... }")
    }
}
