plugins {
    kotlin("jvm") version "2.1.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
    id("org.jetbrains.compose") version "1.8.2"
    application
}
repositories { google(); mavenCentral() }
dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material)
    implementation("org.json:json:20240303")
}
kotlin {
    jvmToolchain(17)
    sourceSets.named("main") {
        kotlin.srcDir("../app/src/main/java")
        kotlin.include("tw/idv/christorng/liveperformer/PortableLoop.kt")
        kotlin.include("tw/idv/christorng/liveperformer/OneDriveProjects.kt")
        kotlin.include("tw/idv/christorng/liveperformer/LoopMath.kt")
        kotlin.include("tw/idv/christorng/liveperformer/ArrangementPlan.kt")
        kotlin.include("tw/idv/christorng/liveperformer/desktop/**")
    }
}
application { mainClass.set("tw.idv.christorng.liveperformer.desktop.DesktopMainKt") }
