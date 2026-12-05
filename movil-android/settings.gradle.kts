// Android-Manager para Android, en Kotlin (antes era Qt sin ventana con la lógica en C++ de gui/ y la pantalla en
// Compose, unidas por Puente). Mismo paquete y misma firma: se instala encima de la versión Qt y sigue con los mismos
// ajustes (los lee de files/Android-Manager.ini la primera vez), el historial de descargas y la clave del servidor.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "android-manager-movil"
include(":app")
includeBuild("../comun-android")      // com.sebastian:comun-android (git subtree de comun-android)
