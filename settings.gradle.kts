logger.lifecycle("""
## Building BlueMap ...
Java: ${System.getProperty("java.version")}
JVM: ${System.getProperty("java.vm.version")} (${System.getProperty("java.vendor")})
Arch: ${System.getProperty("os.arch")} 
""")

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven ("https://maven.minecraftforge.net" )
        maven ("https://maven.fabricmc.net/" )
        maven ("https://maven.neoforged.net/releases" )
    }
}

rootProject.name = "bluemap"

includeBuild("api")

include(":core")
include(":common")

fun implementation(name: String) {
    val project = ":$name"
    include(project)
    project(project).projectDir = file("implementations/$name")
}

// Local fork convenience: -PpaperOnly=true avoids configuring the other platform modules.
val paperOnly = providers.gradleProperty("paperOnly").orNull?.toBoolean() ?: false
if (paperOnly) {
    implementation("cli")
    implementation("paper")
} else {
    implementation("cli")
    implementation("forge")
    implementation("neoforge")
    implementation("paper")
    implementation("spigot")
    implementation("sponge")
}
