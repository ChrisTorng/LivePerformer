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
    testImplementation("junit:junit:4.13.2")
}
kotlin {
    jvmToolchain(17)
    sourceSets.named("main") {
        kotlin.srcDir("../app/src/main/java")
        kotlin.include("tw/idv/christorng/liveperformer/PortableLoop.kt")
        kotlin.include("tw/idv/christorng/liveperformer/MidiInputProfile.kt")
        kotlin.include("tw/idv/christorng/liveperformer/GmPrograms.kt")
        kotlin.include("tw/idv/christorng/liveperformer/CloudProjects.kt")
        kotlin.include("tw/idv/christorng/liveperformer/LoopMath.kt")
        kotlin.include("tw/idv/christorng/liveperformer/ArrangementPlan.kt")
        kotlin.include("tw/idv/christorng/liveperformer/desktop/**")
    }
    sourceSets.named("test") {
        kotlin.srcDir("../app/src/test/java")
        kotlin.include("tw/idv/christorng/liveperformer/ArrangementPlanTest.kt")
        kotlin.include("tw/idv/christorng/liveperformer/PortableLoopTest.kt")
        kotlin.include("tw/idv/christorng/liveperformer/MidiInputProfileTest.kt")
        kotlin.include("tw/idv/christorng/liveperformer/CloudProjectsTest.kt")
    }
}
application { mainClass.set("tw.idv.christorng.liveperformer.desktop.DesktopMainKt") }
