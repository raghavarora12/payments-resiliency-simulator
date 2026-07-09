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
    // Required alongside resilience4j-spring-boot4 for its @CircuitBreaker/@Retry annotations to
    // actually take effect: those are real AspectJ @Aspect classes, and without aspectjweaver on
    // the classpath Spring silently never turns them into proxying advisors (no error - the
    // annotations just become inert). payment-network-authorizer and network-clearing-processor
    // get aspectjweaver for free transitively via spring-boot-starter-data-jpa (spring-data-jpa ->
    // spring-aspects -> aspectjweaver); merchant-api has no direct DB dependency, so it never
    // picked this up. Depending on spring-aspects directly (version resolved by the Spring Boot
    // BOM, same as every other unversioned org.springframework:* dependency here) pulls in exactly
    // the same aspectjweaver transitively - spring-boot-starter-aop isn't published for this Spring
    // Boot version, unlike Boot 3.x.
    implementation("org.springframework:spring-aspects")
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
