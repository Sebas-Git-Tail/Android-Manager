# R8 en la versión final (build.gradle): achica Compose y lo demás de AndroidX. No hay que tocar lo que se
# llama por nombre desde C++ con JNI (Puente, ServicioTarea, Recordatorio, ClienteHttp, Instalador…) ni Qt.
-keep class org.qtproject.qt.** { *; }
-keep class com.sebastian.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn org.qtproject.qt.**
