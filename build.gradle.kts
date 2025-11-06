plugins {
    java
}

group = "burp"
version = "1.0.0"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

dependencies {
    // Burp ships Montoya at runtime, so we only need it to compile.
    compileOnly("net.portswigger.burp.extensions:montoya-api:2025.10")

    // Gson for JSON parsing (introspection schema)
    implementation("com.google.code.gson:gson:2.10.1")
}

tasks.jar {
    archiveBaseName.set("graphql-operations-extractor")
    archiveVersion.set(version.toString())

    // Include Gson in the JAR
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
