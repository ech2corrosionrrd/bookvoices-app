import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.androidx.baselineprofile)
}

// Дані для підпису релізу читаємо з keystore.properties (файл у .gitignore).
// Шаблон — keystore.properties.example.
val releaseKeystore: Properties? = rootProject.file("keystore.properties")
    .takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use { load(it) } } }

// FOSS-збірка без пропрієтарних бібліотек Google Play (`-Pfoss=true`, для F-Droid / IzzyOnDroid).
// За замовчуванням збирається звичайний варіант для Google Play, без зміни імен Gradle-задач.
val isFossBuild: Boolean = providers.gradleProperty("foss")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)
    .get()

android {
    namespace = "ua.nichnyk.listen"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.bookvoices"
        minSdk = 26
        targetSdk = 36
        // Версія приходить із тега релізу — див. кореневий build.gradle.kts.
        // Тут її не тримаємо: інакше APK з іменем 1.2.0 знову міг би виявитися
        // версією 1.1.0 усередині.
        versionCode = rootProject.extra["appVersionCode"] as Int
        versionName = rootProject.extra["appVersionName"] as String
        vectorDrawables.useSupportLibrary = true
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "IS_FOSS", isFossBuild.toString())
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore.getProperty("storeFile"))
                storePassword = releaseKeystore.getProperty("storePassword")
                keyAlias = releaseKeystore.getProperty("keyAlias")
                keyPassword = releaseKeystore.getProperty("keyPassword")
                // v1 (JAR signing) потрібен лише до API 24; minSdk тут 26,
                // тому вимикаємо — це зайві файли в APK і повільніша верифікація.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Підписуємо релізним ключем лише якщо є keystore.properties (не в VCS).
            // Інакше збірка лишається непідписаною — краще, ніж падати або підписувати чужим ключем.
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // debug свідомо використовує стандартний debug-keystore Android SDK,
        // щоб релізний ключ ніколи не потрапляв у тестові збірки.
        // Суфікс — щоб debug ставав поряд із версією з Play, а не вимагав її
        // видалити (інший підпис) разом із полицею, прогресом і Pro власника.
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // local.properties Android Studio генерує без екранування; AGP читає його коректно,
        // а сам файл у .gitignore. Решта перевірок лишається блокувальною.
        disable += "PropertyEscape"
        abortOnError = true
        warningsAsErrors = false
        checkDependencies = true
        sarifReport = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric читає маніфест і ресурси зі справжньої збірки.
        unitTests.all {
            it.systemProperty("robolectric.logging.enabled", "false")
            // FormalAddressTest читає тексти магазину поза модулем. Без цих входів Gradle
            // вважає тести актуальними після правки опису й не переганяє їх.
            it.inputs.dir(rootProject.file("fastlane/metadata"))
                .withPropertyName("storeTexts").withPathSensitivity(PathSensitivity.RELATIVE)
            it.inputs.files(rootProject.fileTree("docs/play-store") { include("listing-*-all-languages.md") })
                .withPropertyName("storeListings").withPathSensitivity(PathSensitivity.RELATIVE)
        }
    }
}

// Room експортує схему БД у app/schemas — потрібно для тестів міграцій.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Схеми Room — вхідні дані для androidTest міграцій.
android.sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")
android.sourceSets.getByName("main").kotlin.directories.add(if (isFossBuild) "src/foss/java" else "src/play/java")

dependencies {
    // GHSA-xxph-c9ww-hj94 (guava < 33.7.2): приходить транзитивно з media3-common 1.11.1.
    // Вразливість у Java-десеріалізації, якої застосунок не використовує, але версію піднімаємо.
    constraints {
        implementation("com.google.guava:guava:33.8.0-android") {
            because("GHSA-xxph-c9ww-hj94: media3 тягне 33.3.1-android")
        }
    }

    implementation(platform(libs.compose.bom))
    androidTestImplementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.process)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.common)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.concurrent.futures.ktx)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.work.runtime.ktx)
    if (!isFossBuild) {
        implementation(libs.play.billing.ktx)
    }

    // Ставить згенерований baseline-профіль на пристрій. Поза Google Play це єдиний
    // спосіб, яким профіль узагалі потрапляє в ART.
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.kotlinx.coroutines.test)
    // Robolectric дає Room, DataStore і ViewModel у звичайному JVM-тесті: раніше
    // все, що торкалося Android, можна було перевірити лише на емуляторі — тобто
    // в найповільнішій і найкрихкішій задачі CI.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.arch.core.testing)
    testImplementation(libs.room.testing)
    // WorkManagerTestInitHelper: перевіряємо, що планувальник WebDAV справді ставить і скасовує роботи.
    testImplementation(libs.androidx.work.testing)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.room.testing)
    // Тести Compose: перевіряють намальоване, а не лише дані під ним. Манифест
    // debug-збірки приносить порожню ComponentActivity, у якій живе createComposeRule.
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
