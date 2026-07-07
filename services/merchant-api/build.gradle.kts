// merchant-api: merchant-facing entry point (Phase 3). No direct DB access beyond Redis - it
// proxies GET /payments/{id} to payment-network-authorizer's stored result (see PLAN.md D12).
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    // Boot 4 split RestClient's autoconfiguration (the RestClient.Builder bean AuthorizerClient
    // needs) out of spring-boot-starter-web into its own starter.
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation(libs.resilience4j.spring.boot4)
    implementation(libs.spring.cloud.starter.vault.config)

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // Boot 4 split @WebMvcTest out of spring-boot-test-autoconfigure into its own module.
    testImplementation("org.springframework.boot:spring-boot-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    // Testcontainers 2.x renamed its extension modules with a testcontainers- prefix (this was
    // org.testcontainers:junit-jupiter pre-2.0) - Spring Boot 4.0.7's BOM already tracks 2.0.5.
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
}
