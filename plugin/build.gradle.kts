plugins {
    `java-library`
    id("io.papermc.paperweight.userdev") version "2.0.0-beta.24"
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(21)
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // Paper API + server internals (Mojang mappings). The packet guard needs net.minecraft.* classes,
    // so plain paper-api is not enough - the dev bundle provides both for compilation only.
    paperweight.paperDevBundle("1.21.11-R0.1-SNAPSHOT")
    implementation(project(":core"))
}

// The server runs on Mojang mappings, so no reobfuscation is needed; paperweight stamps the jar manifest
// with "paperweight-mappings-namespace: mojang" so Paper does not try to remap it.
paperweight.reobfArtifactConfiguration = io.papermc.paperweight.userdev.ReobfArtifactConfiguration.MOJANG_PRODUCTION

tasks {
    processResources {
        val version = project.version
        inputs.property("version", version)
        filesMatching("plugin.yml") { expand("version" to version) }
    }
    jar {
        archiveBaseName = "MiniAC"
        // ship the pure core classes inside the plugin jar
        from(project(":core").sourceSets.main.get().output)
    }
    compileJava {
        options.encoding = "UTF-8"
        options.release = 21
    }
}
