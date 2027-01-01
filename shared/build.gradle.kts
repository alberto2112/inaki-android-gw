plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
}

// What the Android and desktop apps have in common. A plain JVM module on purpose: nothing of
// Android compiles here.

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core"))
    // The annotations only: each app declares its own database and runs Room's compiler.
    api(libs.androidx.room.common)
    api(libs.androidx.datastore.preferences.core)
    api(libs.androidx.lifecycle.viewmodel)
    // Each app brings the Coil of its platform.
    compileOnly(libs.coil.core)

    // What the tests of the apps use too.
    testFixturesApi(libs.junit)
    testFixturesApi(libs.kotlinx.coroutines.test)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
