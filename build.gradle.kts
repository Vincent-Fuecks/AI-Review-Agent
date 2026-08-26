import org.gradle.api.tasks.compile.JavaCompile

plugins {
    id("java")
    application
}

group = "org.vf"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

// Compile to Java 17 bytecode with whatever JDK (17 or 21) runs Gradle,
// so the project builds on both Java 17 and Java 21 machines.
tasks.withType<JavaCompile>().configureEach {
    options.release = 17
}

application {
    mainClass = "org.vf.Main"
}

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.3")
    implementation("org.tomlj:tomlj:1.1.1")
    testImplementation(platform("org.junit:junit-bom:6.0.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--add-modules", "jdk.httpserver")
}

tasks.compileTestJava {
    options.compilerArgs.add("--add-modules=jdk.httpserver")
}

// Build a self-contained jar so AC01 works: java -jar review-agent.jar <repo>
tasks.jar {
    manifest {
        attributes["Main-Class"] = "org.vf.Main"
    }
    archiveFileName = "review-agent.jar"
    from(configurations.runtimeClasspath.map { files ->
        files.map { if (it.isDirectory) it else zipTree(it) }
    })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
