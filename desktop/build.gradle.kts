plugins {
    kotlin("jvm") version "2.1.21"
    application
}
repositories { mavenCentral() }
dependencies { implementation("org.json:json:20240303") }
kotlin {
    jvmToolchain(17)
    sourceSets.named("main") {
        kotlin.srcDir("../app/src/main/java")
        kotlin.include("tw/idv/christorng/liveperformer/PortableLoop.kt")
        kotlin.include("tw/idv/christorng/liveperformer/LoopMath.kt")
        kotlin.include("tw/idv/christorng/liveperformer/ArrangementPlan.kt")
        kotlin.include("tw/idv/christorng/liveperformer/desktop/**")
    }
}
application { mainClass.set("tw.idv.christorng.liveperformer.desktop.DesktopMainKt") }
