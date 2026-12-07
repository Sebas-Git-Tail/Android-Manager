# Android-Manager

App de Android (solo celular) para bajar videos y música con yt-dlp, directo o con el servidor de la casa, hacer
respaldos por rsync/SSH y manejar el servidor y Minecraft. Desde la 1.15.0 es **Kotlin + Compose**, en `movil-android/`.

La versión vieja en Qt/C++ (`gui/`, el `android/` de Qt, `tests/`, `Compilar.sh`) está en
`~/Repo/Legacy/Android-Manager/codigo-qt-cpp` del servidor: no se usa ni se compila. En la raíz quedan `nativos/` y
`Preparar-binarios.sh`, que arman los programas nativos, y `comun/` (comun-qt), que solo se usa por sus íconos SVG.
`android/` solo guarda los nativos, fuera de git.

## Dónde está cada cosa (`movil-android/app/src/main/kotlin/com/sebastian/androidmanager/`)
- `Pagina*.kt`: una pantalla cada una (Descargas, Pistas, Respaldo, Servidor, Minecraft…). `Portada.kt`, `Piezas.kt`
  y `Estado.kt` son la navegación y las piezas comunes.
- `nucleo/`: lo que se lee y se arma sin Android (salida de rsync, respuestas del servidor, Minecraft, historial,
  ajustes que dejó la versión Qt). Es lo que cubren las pruebas.
- `logica/`, `base/`, `ServicioTarea.kt`: las tareas largas (descargas, respaldo) y el servicio que las mantiene vivas.
- Íconos: los SVG están en `movil-android/iconos/` (y en `comun/ui/iconos/`). `movil-android/Iconos-android.py` los
  pasa a `app/src/main/res/drawable/ic_*.xml`: un ícono nuevo se agrega a su lista `USADOS`, no se dibuja a mano.
- `comun-android/` viene por `git subtree`: **no se edita acá**. Se cambia en `../comun-android` y se trae con `git subtree pull`.

## Compilar y probar
Usar siempre `--no-daemon`, para que no quede Gradle abierto:
```bash
export ANDROID_HOME=~/Android/Sdk JAVA_HOME=/usr/lib/jvm/java-17-openjdk   # el Java por defecto (27) no sirve
cd movil-android && ./gradlew --no-daemon :app:testDebugUnitTest
```
Lo que se pueda probar sin Android va en `nucleo/` con su prueba en `NucleoTest.kt`.

Las pruebas corren sin nada más (así las corre el CI). **Para armar el APK** hacen falta los programas nativos
(`android/libs/arm64-v8a/*.so` y `android/assets/entorno.tgz`): sin ellos, la tarea `revisarNativos` corta al
empaquetar. No están en git: o se arman con `Preparar-binarios.sh`, o se copian de `~/Compilar/apk/Android-Manager/android/`
(`cp -r ~/Compilar/apk/Android-Manager/android/{libs,assets} android/`).
`movil-android/compilar-apk.sh` corre las pruebas, compila el release y lo firma con la clave de `~/.android`, que
tiene que ser la misma de siempre o Android no instala encima. Para probar en un celular o emulador:
`adb install -r`, y al terminar cerrar el emulador y `adb`.

## Reglas
- La app conserva los ajustes de la versión Qt (`AjustesIni` lee el QSettings viejo): no romper esa lectura.
- Los programas que se ejecutan tienen que ir como `lib*.so` en `jniLibs`, porque Android no deja ejecutar otra cosa.
- Textos en español rioplatense, sin jerga. Modo claro y oscuro.
- La versión es `val versionProyecto = "x.y.z"` en `movil-android/app/build.gradle.kts` (de ahí la lee `publicar.sh`).
  `NOVEDADES.md` va adentro del APK.

## Versiones y publicación
- `NOVEDADES.md`: una sección por versión, escrita para la familia y sin jerga. Lo técnico va con `[Sebastián]`,
  que solo aparece en sus equipos.
- Commits en español, con la versión adelante cuando corresponde (`1.15.0: …`, `movil-android: …`).
- Publicar se hace siempre con la skill `publicar`, y solo con el OK de Sebastián. Desde la PC: commit y
  `git push` a `origin` (el servidor). Nunca push a GitHub desde acá.
