// Android-Manager: descargas de videos y música con yt-dlp, respaldo del celular con rsync y, solo para
// Sebastián, las acciones del servidor (Servidor) y los servidores de Minecraft de su PC (Minecraft).
//
// Desde la 1.14.0 la interfaz es Kotlin (Jetpack Compose, en android/src/…): los campos de texto y el
// teclado son los nativos de Android. Esta lógica corre sin ventana dentro de un servicio
// (ServicioQt.kt) y la interfaz la ve por el puente (Puente.h): los mismos objetos que antes veía QML.

#include "ConfigServidor.h"
#include "Descargas.h"
#include "Fallas.h"
#include "Herramientas.h"
#include "Minecraft.h"
#include "ModeloApps.h"
#include "Novedades.h"
#include "Puente.h"
#include "Respaldo.h"
#include "Servidor.h"
#include "Sistema.h"

#include <QtCore/private/qandroidextras_p.h>

int main(int argc, char *argv[])
{
    // Sin esto, Qt frena el bucle de eventos con la app en segundo plano y las descargas y los respaldos
    // se quedarían esperando (nadie leería la salida de yt-dlp y rsync)
    qputenv("QT_BLOCK_EVENT_LOOPS_WHEN_SUSPENDED", "0");

    // QAndroidService (y no QCoreApplication): le avisa a Java que el servicio terminó de arrancar
    QAndroidService app(argc, argv);
    QCoreApplication::setApplicationName(QStringLiteral("Android-Manager"));
    QCoreApplication::setApplicationVersion(QStringLiteral(VERSION_PROGRAMA));
    soporte::iniciarFallas();       // si se cierra por una falla, manda un informe (comun/soporte)

    Herramientas herramientas;
    Descargas videos(Descargas::Tipo::Videos, &herramientas);
    Descargas musica(Descargas::Tipo::Musica, &herramientas);
    Respaldo respaldo(&herramientas);
    Servidor servidor(&herramientas);    // sección Servidor (solo Sebastián: se activa a mano)
    Minecraft minecraft(&herramientas, &servidor);    // sección Minecraft (usa la clave de Servidor)
    Sistema sistema(&videos, &musica, &respaldo);
    // «Apps y actualizaciones» (comun/apps): versión nueva de esta app y las otras para instalar
    apps::ModeloApps modeloApps(QStringLiteral("Android-Manager"));
    // Qué cambió en cada versión e informe de fallas (comun/soporte)
    soporte::Novedades novedades;

    puente::registrar(QStringLiteral("Herramientas"), &herramientas);
    puente::registrar(QStringLiteral("Videos"), &videos);
    puente::registrar(QStringLiteral("Musica"), &musica);
    puente::registrar(QStringLiteral("Respaldo"), &respaldo);
    puente::registrar(QStringLiteral("Servidor"), &servidor);
    puente::registrar(QStringLiteral("Minecraft"), &minecraft);
    puente::registrar(QStringLiteral("Sistema"), &sistema);
    puente::registrar(QStringLiteral("Apps"), &modeloApps);
    puente::registrar(QStringLiteral("Novedades"), &novedades);
    puente::listo();

    herramientas.preparar();
    // Datos del servidor (IPs, carpeta de respaldos) desde servidor.json, una vez por día
    ConfigServidor::instancia().actualizar();

    const int codigo = app.exec();
    // Si se sale con algo en curso, que no queden procesos sueltos (se cortan sin esperar)
    sistema.cancelarTodo();
    servidor.cortarAlSalir();
    minecraft.cancelarTodo();
    return codigo;
}
