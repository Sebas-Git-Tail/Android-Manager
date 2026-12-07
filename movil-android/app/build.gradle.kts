import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// La versión de la app: se cambia acá (publicar.sh la lee de esta línea).
// versionCode = mayor*10000 + menor*100 + parche: Android solo instala encima si es mayor.
val versionProyecto = "1.15.0"
val (mayor, menor, parche) = versionProyecto.split(".").map { it.toInt() }

android {
    namespace = "com.sebastian.androidmanager"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.sebastian.androidmanager"
        minSdk = 30            // Android 11, como antes
        targetSdk = 35
        versionCode = mayor * 10000 + menor * 100 + parche
        versionName = versionProyecto
        ndk { abiFilters += "arm64-v8a" }    // los programas (yt-dlp, rsync, ssh, ffmpeg) solo están para arm64
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        // Los programas van como lib*.so y se ejecutan desde nativeLibraryDir: tienen que quedar extraídos
        jniLibs.useLegacyPackaging = true
    }
    sourceSets["main"].apply {
        // Los programas compilados para Android (lib*.so) y el entorno de Python con yt-dlp (entorno.tgz): no están
        // en git, los arma ~/Compilar (ver android/libs y android/assets en .gitignore)
        jniLibs.srcDir("../../android/libs")
        assets.srcDir("../../android/assets")
        // NOVEDADES.md de la raíz va en assets/ (comun-android/soporte/Novedades lo lee de ahí)
        assets.srcDir(layout.buildDirectory.dir("generated/novedades"))
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

val copiarNovedades by tasks.registering(Copy::class) {
    from(rootProject.file("../NOVEDADES.md"))
    into(layout.buildDirectory.dir("generated/novedades"))
}
// Sin los programas la app arranca pero no puede descargar ni respaldar: mejor que no compile
val revisarNativos by tasks.registering {
    val libs = rootProject.file("../android/libs/arm64-v8a")
    val entorno = rootProject.file("../android/assets/entorno.tgz")
    doLast {
        val faltan = listOf("dbclient", "dropbearkey", "ffmpeg", "ffprobe", "python", "qjs", "rsync")
            .filter { !File(libs, "lib$it.so").exists() }
        if (faltan.isNotEmpty() || !entorno.exists())
            throw GradleException("Faltan los programas nativos en android/libs o android/assets (${faltan.joinToString()})")
    }
}
tasks.named("preBuild") { dependsOn(copiarNovedades) }
// Se revisan al empaquetar el APK, no antes: las pruebas JVM no los necesitan
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(revisarNativos) }

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation("com.sebastian:comun-android")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
