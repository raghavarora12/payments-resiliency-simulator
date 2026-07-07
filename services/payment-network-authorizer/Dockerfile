# Build context must be the repo root (Gradle multi-module - settings.gradle.kts needs every
# subproject's build.gradle.kts present to configure the build), e.g.:
#   docker build -f services/payment-network-authorizer/Dockerfile .
FROM eclipse-temurin:17-jdk-alpine AS build
WORKDIR /workspace
# Build files first, copied separately from source, so a source-only change doesn't bust Docker's
# layer cache for the (slow) dependency-resolution step below.
COPY gradlew gradlew.bat build.gradle.kts settings.gradle.kts ./
COPY gradle gradle
COPY services/merchant-api/build.gradle.kts services/merchant-api/build.gradle.kts
COPY services/payment-network-authorizer/build.gradle.kts services/payment-network-authorizer/build.gradle.kts
COPY services/network-clearing-processor/build.gradle.kts services/network-clearing-processor/build.gradle.kts
RUN ./gradlew :services:payment-network-authorizer:dependencies --no-daemon
# Now the real source - only this module's bootJar is built, so only its source is needed.
COPY services/payment-network-authorizer/src services/payment-network-authorizer/src
RUN ./gradlew :services:payment-network-authorizer:bootJar --no-daemon

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
# Non-root - defense in depth, not itself a SPEC.md requirement but cheap to add.
RUN addgroup -S spring && adduser -S spring -G spring
COPY --from=build /workspace/services/payment-network-authorizer/build/libs/payment-network-authorizer-*.jar app.jar
USER spring
# Documentation only (Docker doesn't enforce EXPOSE) - business port 8090, management/admin-chaos
# port 9090, per PLAN.md D2/D7.
EXPOSE 8090 9090
ENTRYPOINT ["java", "-jar", "app.jar"]
