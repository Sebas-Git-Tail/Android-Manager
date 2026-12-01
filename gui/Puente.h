// Puente entre la lógica (los QObject de C++) y la interfaz de Android, que desde la 1.14.0 es Kotlin
// (Jetpack Compose) y no QML: así el teclado y los campos de texto son los nativos de Android.
//
// Qt corre sin ventana en un servicio (ServicioQt.kt). La interfaz ve los mismos objetos que veía QML
// (Videos, Musica, Respaldo, Servidor, Minecraft, Sistema, Herramientas, Apps, Novedades):
//   - cada propiedad (Q_PROPERTY) llega como JSON al empezar y cada vez que avisa que cambió;
//   - los modelos (QAbstractItemModel) llegan como una propiedad «filas» (lista de objetos por rol);
//   - las demás señales (avisar, pedirEleccion, lineaConsola…) llegan como eventos con sus argumentos;
//   - la interfaz cambia propiedades y llama a funciones Q_INVOKABLE por nombre (Puente.kt).
//
// Mensajes a Kotlin (Puente.evento):
//   {"t":"p","o":"Videos","p":{"estado":"…","ocupada":true}}      propiedades
//   {"t":"s","o":"Minecraft","s":"lineaConsola","a":["…"]}        señal con sus argumentos
//   {"t":"listo"}                                                  ya están todos los objetos
// Pedidos de Kotlin (Puente.nativoPedir, devuelve {"r":…} o {"error":"…"}):
//   {"o":"Videos","m":"descargar","a":[]}                          llamar a una función
//   {"o":"Videos","w":"urls","v":"https://…"}                       cambiar una propiedad

#pragma once

#include <QString>

class QObject;

namespace puente {

// Registra un objeto con su nombre. Las propiedades QObject* CONSTANT (Videos.descargados,
// Videos.pistas) se registran solas como «Videos.descargados».
void registrar(const QString &nombre, QObject *objeto);

// Manda todo lo registrado y avisa que la lógica está lista
void listo();

}
