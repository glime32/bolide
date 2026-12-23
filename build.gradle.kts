plugins {
    java
}

group = "bolide"
version = "1.0.2"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.enginehub.org/repo/")
    maven("https://jitpack.io") { content { includeGroup("com.github.GriefPrevention") } }
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.277-stable")
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:7.0.22")
    compileOnly("com.github.GriefPrevention:GriefPrevention:16.18.8") { isTransitive = false }
    testImplementation("io.papermc.paper:paper-api:26.3.build.277-stable")
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filesMatching("paper-plugin.yml") { expand(props) }
}

tasks.test {
    useJUnitPlatform()
}
