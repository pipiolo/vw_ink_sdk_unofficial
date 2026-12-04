import java.util.Base64

plugins {
    id("com.android.application")
}

// Firma fija para las compilaciones de prueba: asi Android actualiza la app encima de la
// anterior (sin desinstalar) y no se pierden hojas, tareas ni la sesion de Outlook.
val signingKeystore = layout.buildDirectory.file("agenda-debug.keystore").get().asFile
val signingKeystoreText = file("debug.keystore.b64")
if (signingKeystoreText.exists()) {
    signingKeystore.parentFile.mkdirs()
    signingKeystore.writeBytes(Base64.getMimeDecoder().decode(signingKeystoreText.readText()))
}

android {
    namespace = "io.github.vwunofficial.agenda"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "io.github.vwunofficial.agenda"
        minSdk = 26
        targetSdk = 30
        versionCode = 1
        // la version incluye la rama y el commit (en GitHub Actions) para saber que APK se esta usando
        val ref = (System.getenv("GITHUB_REF_NAME") ?: "local").replace(Regex("[^A-Za-z0-9._/-]"), "")
        val sha = (System.getenv("GITHUB_SHA") ?: "").take(7)
        versionName = "0.1.0 " + ref + (if (sha.isNotEmpty()) " @" + sha else "")
    }

    signingConfigs {
        getByName("debug") {
            storeFile = signingKeystore
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":viwoods-ink"))
}
