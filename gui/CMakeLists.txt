# Android-Manager: versión para Android del Manager (descargas de videos y música, y respaldo).
# Se compila con ../Compilar.sh. Desde la 1.14.0 la interfaz es Kotlin con Jetpack Compose (android/src) y
# esta lógica en C++ corre sin ventana en un servicio; se hablan por el puente (Puente.h).

cmake_minimum_required(VERSION 3.21)
project(AndroidManager VERSION 1.15.0 LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Sin QML: la interfaz es Kotlin (android/src). Gui solo porque androiddeployqt exige el plugin de
# plataforma de Android; CorePrivate por QAndroidService (Qt corre sin ventana en un servicio).
find_package(Qt6 6.8 REQUIRED COMPONENTS Core CorePrivate Gui Network)
qt_standard_project_setup(REQUIRES 6.8)
set(QT_NO_PRIVATE_MODULE_WARNING ON)

set(COMUN_DESCARGAS_NUCLEO ON)
set(COMUN_RED ON)
set(COMUN_APPS ON)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../comun ${CMAKE_CURRENT_BINARY_DIR}/comun)

qt_add_executable(Android-Manager
    main.cpp
    Puente.cpp Puente.h
    Rutas.h
    Plataforma.cpp Plataforma.h
    Herramientas.cpp Herramientas.h
    Descargas.cpp DescargasServidor.cpp Descargas.h
    EstadoRemoto.cpp EstadoRemoto.h
    HistorialDescargas.cpp HistorialDescargas.h
    ModeloPistas.cpp ModeloPistas.h
    Respaldo.cpp Respaldo.h
    AnalisisRsync.cpp AnalisisRsync.h
    Servidor.cpp Servidor.h
    ComandoServidor.cpp ComandoServidor.h
    Minecraft.cpp Minecraft.h
    AnalisisMinecraft.cpp AnalisisMinecraft.h
    Sistema.cpp Sistema.h
)
target_link_libraries(Android-Manager PRIVATE Qt6::Core Qt6::CorePrivate Qt6::Gui Qt6::Network
                      comun_descargas_nucleo comun_red comun_apps)
target_compile_definitions(Android-Manager PRIVATE VERSION_PROGRAMA="${PROJECT_VERSION}")
comun_novedades(Android-Manager ${CMAKE_CURRENT_SOURCE_DIR}/../NOVEDADES.md)   # qué cambió en cada versión (comun/soporte)

math(EXPR CODIGO_VERSION "${PROJECT_VERSION_MAJOR} * 10000 + ${PROJECT_VERSION_MINOR} * 100 + ${PROJECT_VERSION_PATCH}")

set_target_properties(Android-Manager PROPERTIES
    QT_ANDROID_PACKAGE_SOURCE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../android"
    QT_ANDROID_PACKAGE_NAME "com.sebastian.androidmanager"
    QT_ANDROID_MIN_SDK_VERSION 30
    QT_ANDROID_TARGET_SDK_VERSION 35
    QT_ANDROID_VERSION_NAME "${PROJECT_VERSION}"
    QT_ANDROID_VERSION_CODE ${CODIGO_VERSION}
)
