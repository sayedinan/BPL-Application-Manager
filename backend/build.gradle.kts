plugins {
    java
    jacoco
    id("com.diffplug.spotless") version "8.12.0"
    id("org.springframework.boot") version "3.5.16"
    id("io.spring.dependency-management") version "1.1.7"
}

group = "com.bpl.orderapp"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        // SPEC §10 pins Java 25. System currently has 25 available,
        // so the build will download a 25 toolchain on the
        // first run (requires internet access). To skip the download
        // and use an existing JDK, override on the command line:
        //   ./gradlew -Dorg.gradle.java.installations.auto-download=false
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

// Security patches newer than what the Spring Boot version above manages.
// Drop each line once Boot manages that version or a later one.
extra["tomcat.version"] = "10.1.62"
extra["jackson-bom.version"] = "2.21.9"
extra["log4j2.version"] = "2.25.5"

repositories {
    mavenCentral()
}

dependencies {
    // Web + validation
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // Security + session-based auth (SPEC §8.1)
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.session:spring-session-jdbc")

    // Persistence (SPEC §3 — JPA + Flyway)
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.flywaydb:flyway-core")
    // SQLite (single-file DB). Versions are managed by the Spring Boot BOM.
    runtimeOnly("org.xerial:sqlite-jdbc")
    implementation("org.hibernate.orm:hibernate-community-dialects")

    // WebSocket / STOMP (SPEC §5)
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    // Email notifications for application offline alerts (notification module)
    implementation("org.springframework.boot:spring-boot-starter-mail")

    // Actuator (SPEC §11.3)
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    // Field-level encryption for SSH credentials (SPEC §8.3).
    // spring-security-crypto ships with the security starter transitively,
    // but it's pulled in explicitly here so the cipher choice isn't
    // accidental if the security starter's deps change.
    implementation("org.springframework.security:spring-security-crypto")

    // SSH for application start/stop/log execution (SPEC §3, §6, §7)
    // Using maintained fork (com.github.mwiede:jsch) for modern SSH key/cipher support.
    // Package names stay the same (com.jcraft.jsch) so no code changes needed.
    implementation("com.github.mwiede:jsch:2.28.8")

    // Rate limiting (SPEC §8.6)
    implementation("com.bucket4j:bucket4j-core:8.10.1")

    // Time types in JSON (java.time.* — SPEC §3.3 all TIMESTAMPTZ)
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")

    // Test
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // A throwaway SSH server on the loopback address, to test SshConnection. Tests only.
    testImplementation("org.apache.sshd:sshd-core:2.20.1")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

tasks.withType<Test> {
    useJUnitPlatform()

    // Notification times are formatted with the computer's language, and the expected
    // email pages in the tests are English. Pinned so tests pass on any computer.
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")

    // SSH_CIPHER_KEY is required by SshCredentialCipher at construction
    // time. There is intentionally NO default in this build script —
    // committing a key value, even a test-only one, would defeat the
    // "encryption key not hardcoded or committed" requirement (SPEC
    // §3.2 / §8.3). The check runs at task-execution time (doFirst)
    // so unrelated tasks like bootRun aren't blocked by it.
    doFirst {
        val key = System.getenv("SSH_CIPHER_KEY")
        if (key == null || key.isEmpty()) {
            throw GradleException(
                "SSH_CIPHER_KEY is not set. Set a 32+ char test-only key in " +
                "the environment before running tests, e.g.\n" +
                "  SSH_CIPHER_KEY='test-only-32-char-key-set-by-CI-not-committed' ./gradlew test"
            )
        }
    }
}

// Pins every dependency version (gradle.lockfile) so builds repeat and CI can scan them.
// After changing a dependency: ./gradlew dependencies --write-locks
dependencyLocking {
    lockAllConfigurations()
}

// Coverage report: ./gradlew test jacocoTestReport
// HTML in build/reports/jacoco/test/html, XML beside it.
tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// The local database lives in ./data (see application-dev.yml); a fresh clone does not have the folder.
tasks.named("bootRun") {
    doFirst { file("data").mkdirs() }
}

// Java layout: ./gradlew spotlessApply fixes it, spotlessCheck verifies it.
// Java sources only: Flyway migrations must never be reformatted.
spotless {
    java {
        target("src/**/*.java")
        palantirJavaFormat("2.103.0")
        removeUnusedImports()
    }
}
