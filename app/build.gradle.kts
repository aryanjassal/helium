plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.androidx.room3)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.elementite.helium"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.elementite.helium"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets.getByName("androidTest").assets.directories.add("src/test/resources")

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.room3.runtime)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.work.runtime)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    ksp(libs.androidx.room3.compiler)
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

val buildEpubRenderer = tasks.register<Exec>("buildEpubRenderer") {
    group = "build"
    description = "Builds the TypeScript EPUB renderer"

    workingDir(project.file("epub-renderer"))

    inputs.file(
        project.file("epub-renderer/package.json")
    )

    inputs.file(
        project.file("epub-renderer/package-lock.json")
    )

    inputs.file(
        project.file("epub-renderer/tsconfig.json")
    )

    inputs.file(
        project.file("epub-renderer/vite.config.ts")
    )

    inputs.file(project.file("epub-renderer/eslint.config.mjs"))
    inputs.dir(project.file("epub-renderer/tooling"))
    inputs.dir(project.file("epub-renderer/tests"))

    inputs.dir(
        project.file("epub-renderer/src")
    )

    inputs.file(
        project.file("epub-renderer/index.html")
    )

    outputs.dir(
        project.file(
            "src/main/assets/epub-renderer"
        )
    )

    commandLine("npm", "run", "build")
}

tasks.named("preBuild") {
    dependsOn(buildEpubRenderer)
}
