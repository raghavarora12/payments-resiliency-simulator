// network-clearing-processor: consumes PaymentAuthorized from both region topics and owns
// clearing_db (settlement table, Phase 5) - same JPA/Flyway/Kafka shape as the authorizer.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    // Boot 4 split KafkaAutoConfiguration (incl. KafkaProperties) out into its own starter -
    // spring-kafka alone doesn't trigger it (same Phase 5c gotcha found in payment-network-authorizer).
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    // Boot 4 split FlywayAutoConfiguration out into its own starter - flyway-database-postgresql
    // alone (the Postgres-specific extension) doesn't trigger it (same Phase 5b gotcha).
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    implementation(libs.resilience4j.spring.boot4)
    implementation(libs.spring.cloud.starter.vault.config)

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // Boot 4 split @WebMvcTest out of spring-boot-test-autoconfigure into its own module.
    testImplementation("org.springframework.boot:spring-boot-webmvc-test")
    testImplementation("org.springframework.kafka:spring-kafka-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    // Testcontainers 2.x renamed its extension modules with a testcontainers- prefix (these were
    // org.testcontainers:{junit-jupiter,postgresql,kafka} pre-2.0) - Spring Boot 4.0.7's BOM
    // already tracks 2.0.5.
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
}
