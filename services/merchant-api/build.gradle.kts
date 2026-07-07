// merchant-api: merchant-facing entry point (Phase 3). No direct DB access beyond Redis - it
// proxies GET /payments/{id} to payment-network-authorizer's stored result (see PLAN.md D12).
dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation(libs.resilience4j.spring.boot4)
    implementation(libs.spring.cloud.starter.vault.config)

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
}
