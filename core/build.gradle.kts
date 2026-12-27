val paper: SourceSet = sourceSets.create("paper") {
    compileClasspath += sourceSets["main"].output
}

configurations[paper.compileClasspathConfigurationName].attributes
    .attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21)

tasks.jar {
    from(paper.output)
}

tasks.named<Jar>("sourcesJar") {
    from(paper.allSource)
}

dependencies {
    api(project(":api"))
    compileOnly("com.mojang:brigadier:1.2.9")
    "paperCompileOnly"(project(":api"))
    "paperCompileOnly"("io.papermc.paper:paper-api:1.20.6-R0.1-SNAPSHOT")
    compileOnly("io.papermc.paper:paper-api:1.20.4-R0.1-SNAPSHOT")
    compileOnly("me.clip:placeholderapi:2.11.6")
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1") { isTransitive = false }

    testImplementation("io.papermc.paper:paper-api:1.20.4-R0.1-SNAPSHOT")
    testImplementation("com.github.seeseemelk:MockBukkit-v1.20:3.78.0")
    testImplementation("com.mojang:brigadier:1.2.9")
    testImplementation("net.bytebuddy:byte-buddy:1.18.17")
    testImplementation("com.github.MilkBowl:VaultAPI:1.7.1") { isTransitive = false }
}

tasks.test {
    useJUnitPlatform {
        excludeTags("perf")
    }
}

tasks.register<Test>("perfTest") {
    group = "verification"
    description = "Runs the simulated 200-player tick budget test."
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform {
        includeTags("perf")
    }
    maxHeapSize = "2g"
    outputs.upToDateWhen { false }
    testLogging {
        showStandardStreams = true
    }
}
