plugins {
    java
    id("org.springframework.boot") version "4.1.4"
}

group = "mz.gestpro"
version = "0.1.0"

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }

repositories { mavenCentral() }

// Classes que violam de propósito uma fronteira, para provar que o teste do Modulith a apanha.
// Num source set próprio porque o Modulith ignora as classes de teste.
val fixtura = sourceSets.create("fixtura")

// Gera src/main/jooq a partir das migrações. O resultado fica no repositório.
val geracao = sourceSets.create("geracao")
sourceSets.main { java.srcDir("src/main/jooq") }

tasks.register<JavaExec>("gerarJooq") {
    description = "Aplica as migrações numa base temporária e gera o código jOOQ (precisa das variáveis GESTPRO_BD_*)."
    classpath = geracao.runtimeClasspath
    mainClass = "GerarJooq"
    args("src/main/resources/db/migration", "src/main/jooq")
}

dependencies {
    testImplementation(fixtura.output)
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    implementation(platform("org.springframework.modulith:spring-modulith-bom:2.1.3"))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.modulith:spring-modulith-starter-core")
    // Argon2id (Spring Security) e certificado próprio da Instalação.
    implementation("org.bouncycastle:bcpkix-jdk18on:1.84")
    // PDF das faturas. Traz a letra Liberation Sans, que se embebe no documento.
    implementation("org.apache.pdfbox:pdfbox:3.0.8")
    runtimeOnly("org.postgresql:postgresql")

    "geracaoImplementation"(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
    "geracaoImplementation"("org.jooq:jooq-codegen")
    "geracaoImplementation"("org.flywaydb:flyway-database-postgresql")
    "geracaoImplementation"("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.modulith:spring-modulith-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial", "-Werror", "-parameters"))
}

springBoot { buildInfo { excludes = setOf("time") } }

tasks.test {
    inputs.dir("../docs/contratos").withPropertyName("contratos").withPathSensitivity(PathSensitivity.RELATIVE)
    useJUnitPlatform()
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; events("failed", "skipped") }
}

tasks.register("prepararServidorDeProva") {
    description = "Compila o servidor de prova e escreve os argumentos de java para o arrancar (cliente/e2e/janela.mjs)."
    val classes = sourceSets.test.get().runtimeClasspath
    val argumentos = layout.buildDirectory.file("servidor-de-prova.args")
    inputs.files(classes)
    outputs.file(argumentos)
    doLast {
        argumentos.get().asFile.writeText("-cp \"${classes.asPath.replace("\\", "\\\\")}\"\nendpointsdeteste.ServidorDeProva\n")
    }
}
