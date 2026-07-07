// payment-network-authorizer: owns authorizer_db (authorization_result + outbox tables, Phase 4)
// and publishes PaymentAuthorized via the outbox pattern - hence spring-kafka alongside JPA/Flyway.
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    // Boot 4 split KafkaAutoConfiguration (incl. KafkaProperties) out into its own starter -
    // spring-kafka alone doesn't trigger it, same pattern as the Flyway starter below.
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    // Boot 4 split FlywayAutoConfiguration out into its own starter - flyway-database-postgresql
    // alone (the Postgres-specific extension) doesn't trigger it.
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
