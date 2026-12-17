plugins {
    id("java")
    id("com.gradleup.shadow") version "9.6.1"
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

val mariadbVersion = "3.5.11"
// Same version as the driver Paper/Folia 26.2 ship on the server classpath. It cannot be shaded:
// relocation breaks its JNI bindings, and the server copy would shadow an unrelocated one anyway.
val sqliteVersion = "3.49.1.0"

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.2.build.135-stable")
    compileOnly("net.luckperms:api:5.5")
    // Loaded at runtime by Paper through plugin.yml "libraries" (LGPL, therefore not shaded).
    compileOnly("org.mariadb.jdbc:mariadb-java-client:$mariadbVersion")

    implementation("com.zaxxer:HikariCP:7.1.0") {
        exclude(group = "org.slf4j")
    }
    compileOnly("org.xerial:sqlite-jdbc:$sqliteVersion")
    testImplementation("org.xerial:sqlite-jdbc:$sqliteVersion")
    implementation("org.bstats:bstats-base:3.2.1")

    testImplementation("io.papermc.paper:paper-api:26.2.build.135-stable")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.junit.jupiter:junit-jupiter-params")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

tasks {
    compileJava {
        options.encoding = "UTF-8"
        options.release = 25
        options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial", "-parameters"))
    }
    compileTestJava {
        options.encoding = "UTF-8"
    }

    test {
        useJUnitPlatform()
        jvmArgs("--enable-native-access=ALL-UNNAMED")
    }

    jar {
        archiveClassifier = "plain"
    }

    shadowJar {
        archiveClassifier = ""
        val libs = "org.chubur.mineTV.libs"
        relocate("com.zaxxer.hikari", "$libs.hikari")
        relocate("org.bstats", "$libs.bstats")
        mergeServiceFiles()
        exclude("META-INF/maven/**", "META-INF/versions/*/module-info.class", "module-info.class")
    }

    assemble {
        dependsOn(shadowJar)
    }

    runServer {
        minecraftVersion("26.2")
        jvmArgs("-Xms2G", "-Xmx2G", "-Dcom.mojang.eula.agree=true", "-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8")
    }

    processResources {
        val props = mapOf("version" to project.version, "mariadbVersion" to mariadbVersion,
            "sqliteVersion" to sqliteVersion)
        inputs.properties(props)
        filesMatching("plugin.yml") {
            expand(props)
        }
        // Licence texts travel with the jar (the root of the archive).
        from(layout.projectDirectory) {
            include("LICENSE", "THIRD_PARTY_NOTICES.md")
        }
    }
}

runPaper.folia.registerTask {
    minecraftVersion("26.2")
    runDirectory = layout.projectDirectory.dir("run-folia")
    jvmArgs("-Xms2G", "-Xmx2G", "-Dcom.mojang.eula.agree=true", "-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8")
}
