plugins {
    java
    id("org.springframework.boot") version "3.3.4"
    id("io.spring.dependency-management") version "1.1.6"
}

group = "com.ticketreservation"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

val testcontainersVersion = "1.20.2"
val archunitVersion = "1.3.0"

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    runtimeOnly("com.mysql:mysql-connector-j")

    testImplementation("org.springframework.boot:spring-boot-starter-test") {
        exclude(group = "org.mockito", module = "mockito-core")
    }
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter:$testcontainersVersion")
    testImplementation("org.testcontainers:mysql:$testcontainersVersion")
    testImplementation("org.assertj:assertj-core")
    testImplementation("com.tngtech.archunit:archunit-junit5:$archunitVersion")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // 단위 vs 통합 분리는 이후 필요 시점에 태그로 (YAGNI)
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}

// bootRun JVM 제약 — AWS EC2 t4g.micro (2 vCPU / 1 GB) 근사치.
// 호스트가 너무 크면 JVM 이 "고성능 서버" 로 동작해 스레드 풀·GC 병렬성이 과다 →
// 측정 수치가 실제 소형 운영 서버보다 유리하게 찍힘.
//
// -Xms == -Xmx : heap 512MB 로 시작부터 고정 (런타임 확장 없음, OOM fail-fast)
// ActiveProcessorCount=2 : JVM 내부 스레드/GC 풀 크기를 2코어 기준으로 (힌트, OS 스케줄링은 못 막음)
//
// GC 세부 튜닝(AlwaysPreTouch, HeapDump 등) 은 Cycle 5 에서.
tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    jvmArgs = listOf(
        "-Xms512m",
        "-Xmx512m",
        "-XX:ActiveProcessorCount=2"
    )
}
