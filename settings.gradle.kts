rootProject.name = "payments-resiliency-simulator"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

include("services:merchant-api")
include("services:payment-network-authorizer")
include("services:network-clearing-processor")
