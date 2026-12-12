repositories {
    maven("https://repo.opencollab.dev/main/")
}

val bots: SourceSet = sourceSets.create("bots")

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.20.4-R0.1-SNAPSHOT")
    implementation(project(":core"))
    "botsImplementation"("org.geysermc.mcprotocollib:protocol:1.21.11-1")
}

val pluginJar = tasks.register<Jar>("perfPlugin") {
    group = "nixlib"
    description = "Builds the NixPerf test plugin with nixLib inside."
    archiveFileName.set("NixPerf.jar")
    destinationDirectory.set(layout.buildDirectory.dir("plugin"))
    from(sourceSets["main"].output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.startsWith("api") || it.name.startsWith("core") }
            .map { zipTree(it) }
    })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.register<JavaExec>("bots") {
    group = "nixlib"
    description = "Connects offline-mode bots: -Pbots.count=100 -Pbots.port=25599 -Pbots.seconds=240"
    classpath = bots.runtimeClasspath
    mainClass.set("dev.nixoly.nixlib.perf.bots.BotSwarm")
    args(
        providers.gradleProperty("bots.port").orElse("25599").get(),
        providers.gradleProperty("bots.count").orElse("100").get(),
        providers.gradleProperty("bots.seconds").orElse("240").get()
    )
}

tasks.named("build") {
    dependsOn(pluginJar)
}
