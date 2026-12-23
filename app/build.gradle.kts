plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pixelwidget"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pixelwidget"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        // commit, z którego zbudowano APK: aplikacja porównuje go z najnowszym wydaniem na GitHubie
        resValue("string", "build_sha", System.getenv("GITHUB_SHA") ?: "dev")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Stały klucz podpisu: kolejne wersje APK instalują się "na wierzch" bez odinstalowywania.
    // Repozytorium jest publiczne, więc klucza nie ma w kodzie — CI odtwarza go z sekretu
    // DEBUG_KEYSTORE_B64 do app/debug.keystore (plik jest w .gitignore).
    signingConfigs {
        getByName("debug") {
            if (file("debug.keystore").exists()) {
                storeFile = file("debug.keystore")
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // lite: instaluje się normalnie (bez dostępu do powiadomień, który blokuje Play Protect przy instalacji spoza sklepu)
    // full: z dostępem do powiadomień (tytuł i okładka z każdego odtwarzacza); wymaga chwilowego wyłączenia skanowania Play Protect
    flavorDimensions += "dist"
    productFlavors {
        create("lite") { dimension = "dist" }
        create("full") { dimension = "dist" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // sprawdzenia wspólne dla testów JVM (Robolectric) i testów na emulatorze
    sourceSets {
        getByName("test").java.srcDir("src/sharedTest/java")
        getByName("androidTest").java.srcDir("src/sharedTest/java")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // LIVE_API=1: test połączeń z prawdziwymi serwerami (pogoda, Wikipedia, NBP, RSS)
            all {
                it.systemProperty("liveApi", System.getenv("LIVE_API") ?: "0")
                // pełna przyczyna błędu testu w logu CI (komunikat i wyjście testu)
                it.testLogging {
                    events("failed")
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    showStandardStreams = false
                    showExceptions = true
                    showCauses = true
                }
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    // odświeżanie przeciągnięciem w dół
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    // mapa pojazdów na żywo (OpenStreetMap)
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    // nagrywanie rozmów: połączenie z debugowaniem bezprzewodowym tego telefonu (Apache-2.0)
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("com.github.MuntashirAkon:sun-security-android:1.1")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    // klient SSH: JSch (BSD) i nowoczesne algorytmy z Bouncy Castle (ta sama odmiana, której używa libadb-android)
    implementation("com.github.mwiede:jsch:2.28.9")
    implementation("org.bouncycastle:bcprov-jdk15to18:1.81")
    // czytnik wiadomości: wyciąganie treści artykułu ze strony (MIT)
    implementation("org.jsoup:jsoup:1.18.3")
    // logowanie Google (Google Tasks)
    implementation("com.google.android.gms:play-services-auth:21.2.0")

    // testy renderujące podglądy motywów do PNG (Robolectric z natywną grafiką)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    // prawdziwe skrypty Apps Script (assets/sheets/*.gs) uruchamiane w testach z atrapą arkusza
    testImplementation("org.mozilla:rhino:1.7.15")

    // testy na prawdziwym Androidzie (emulator w CI)
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
