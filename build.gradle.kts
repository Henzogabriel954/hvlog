plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

allprojects {
    layout.buildDirectory.set(
        file("/mnt/dados/home/henzogabriel954/.cache/team-vlog-build/gradle-build/${rootDir.name}/${project.name}")
    )
}
