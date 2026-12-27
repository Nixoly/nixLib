val jmh: SourceSet = sourceSets.create("jmh") {
    compileClasspath += sourceSets["main"].output
    runtimeClasspath += sourceSets["main"].output
}

configurations[jmh.implementationConfigurationName].extendsFrom(configurations["implementation"])
configurations[jmh.runtimeOnlyConfigurationName].extendsFrom(configurations["runtimeOnly"])

dependencies {
    implementation(project(":core"))
    implementation("io.papermc.paper:paper-api:1.20.4-R0.1-SNAPSHOT")
    implementation("com.github.seeseemelk:MockBukkit-v1.20:3.78.0")
    implementation("net.bytebuddy:byte-buddy:1.18.17")
    "jmhImplementation"("org.openjdk.jmh:jmh-core:1.37")
    "jmhAnnotationProcessor"("org.openjdk.jmh:jmh-generator-annprocess:1.37")
}

tasks.register<JavaExec>("jmh") {
    group = "nixlib"
    description = "Runs the JMH benchmarks. -Pjmh.include=Regex limits the run, -Pjmh.out=file writes JSON."
    dependsOn(jmh.classesTaskName)
    classpath = jmh.runtimeClasspath
    mainClass.set("org.openjdk.jmh.Main")
    jvmArgs("-Duser.language=en", "-Duser.country=US")
    val include = providers.gradleProperty("jmh.include").orElse(".*")
    val out = providers.gradleProperty("jmh.out")
    argumentProviders.add(CommandLineArgumentProvider {
        val list = mutableListOf(include.get(), "-f", "1", "-wi", "3", "-w", "1s", "-i", "5", "-r", "1s", "-prof", "gc", "-jvmArgsAppend", "-Duser.language=en -Duser.country=US -Xmx2g")
        if (out.isPresent) {
            list += listOf("-rf", "json", "-rff", out.get())
        }
        list
    })
}
