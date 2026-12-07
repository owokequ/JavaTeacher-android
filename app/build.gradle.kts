buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

dependencyLocking {
    lockAllConfigurations()
}

abstract class CopyCourse : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun copyCourse() {
        val directory = outputDirectory.get().asFile
        directory.mkdirs()
        sourceFile.get().asFile.copyTo(directory.resolve("course.json"), overwrite = true)
    }
}

val releaseStoreFile = providers.environmentVariable("JAVA_TEACHER_KEYSTORE")
val releaseStorePassword = providers.environmentVariable("JAVA_TEACHER_STORE_PASSWORD")
val releaseKeyAlias = providers.environmentVariable("JAVA_TEACHER_KEY_ALIAS")
val releaseKeyPassword = providers.environmentVariable("JAVA_TEACHER_KEY_PASSWORD")
val releaseSigningAvailable = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { it.isPresent }

android {
    namespace = "com.javateacher"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.javateacher"
        minSdk = 29
        targetSdk = 37
        versionCode = 4
        versionName = "1.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigningAvailable) {
            create("release") {
                storeFile = file(releaseStoreFile.get())
                storePassword = releaseStorePassword.get()
                keyAlias = releaseKeyAlias.get()
                keyPassword = releaseKeyPassword.get()
            }
        }
    }

    buildTypes {
        release {
            if (releaseSigningAvailable) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { compose = true }
    sourceSets.getByName("androidTest").assets.directories.add("schemas")
}

androidComponents.onVariants { variant ->
    val variantName = variant.name.replaceFirstChar(Char::uppercaseChar)
    val copyCourse = tasks.register<CopyCourse>("copy${variantName}Course") {
        sourceFile.set(rootProject.layout.projectDirectory.file("content/course.json"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(copyCourse, CopyCourse::outputDirectory)
}

room3 { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.room.runtime)
    implementation(libs.sqlite.bundled)
    implementation(libs.work.runtime)
    implementation(libs.serialization.json)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.compose.ui.test.junit)
    androidTestImplementation(libs.room.testing)
    debugImplementation(libs.compose.ui.test.manifest)
}
