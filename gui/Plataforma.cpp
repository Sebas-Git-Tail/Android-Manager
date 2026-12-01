#include "Plataforma.h"

#include <QCoreApplication>
#include <QJniEnvironment>
#include <QJniObject>

namespace {

QJniObject contexto()
{
    return QJniObject(QNativeInterface::QAndroidApplication::context());
}

QJniObject cadena(const QString &texto)
{
    return QJniObject::fromString(texto);
}

// new String[]{texto}
jobjectArray arregloDeUna(const QString &texto)
{
    QJniEnvironment entorno;
    jclass claseString = entorno.findClass("java/lang/String");
    return entorno->NewObjectArray(1, claseString, cadena(texto).object<jstring>());
}

} // namespace

namespace Plataforma {

bool tieneAccesoArchivos()
{
    return QJniObject::callStaticMethod<jboolean>("android/os/Environment", "isExternalStorageManager", "()Z");
}

void pedirAccesoArchivos()
{
    const QJniObject paquete = contexto().callObjectMethod("getPackageName", "()Ljava/lang/String;");
    const QJniObject uri = QJniObject::callStaticObjectMethod(
        "android/net/Uri", "parse", "(Ljava/lang/String;)Landroid/net/Uri;",
        cadena(QStringLiteral("package:") + paquete.toString()).object<jstring>());
    QJniObject intent("android/content/Intent", "(Ljava/lang/String;Landroid/net/Uri;)V",
                      cadena(QStringLiteral("android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION")).object<jstring>(),
                      uri.object());
    // El contexto es el servicio de Qt (la interfaz es Kotlin): sin esta marca, Android no deja abrir una pantalla
    intent.callObjectMethod("addFlags", "(I)Landroid/content/Intent;", jint(0x10000000));   // FLAG_ACTIVITY_NEW_TASK
    contexto().callMethod<void>("startActivity", "(Landroid/content/Intent;)V", intent.object());
    QJniEnvironment().checkAndClearExceptions();
}

void pedirNotificaciones()
{
    // Los permisos se piden desde una pantalla: lo hace la actividad de Kotlin (Puente.kt)
    QJniObject::callStaticMethod<void>("com/sebastian/androidmanager/Puente", "pedirNotificaciones", "()V");
    QJniEnvironment().checkAndClearExceptions();
}

QString nombreDispositivo()
{
    const QJniObject resolver = contexto().callObjectMethod("getContentResolver", "()Landroid/content/ContentResolver;");
    const QString nombre = QJniObject::callStaticObjectMethod(
        "android/provider/Settings$Global", "getString",
        "(Landroid/content/ContentResolver;Ljava/lang/String;)Ljava/lang/String;",
        resolver.object(), cadena(QStringLiteral("device_name")).object<jstring>()).toString().trimmed();
    QJniEnvironment().checkAndClearExceptions();
    if (!nombre.isEmpty())
        return nombre;
    return QJniObject::getStaticObjectField("android/os/Build", "MODEL", "Ljava/lang/String;").toString();
}

void avisarArchivoNuevo(const QString &ruta)
{
    QJniObject::callStaticMethod<void>(
        "android/media/MediaScannerConnection", "scanFile",
        "(Landroid/content/Context;[Ljava/lang/String;[Ljava/lang/String;Landroid/media/MediaScannerConnection$OnScanCompletedListener;)V",
        contexto().object(), arregloDeUna(ruta), nullptr, nullptr);
}

QString iniciarServicio(const QString &texto)
{
    const QString error = QJniObject::callStaticObjectMethod(
        "com/sebastian/androidmanager/ServicioTarea", "iniciar",
        "(Landroid/content/Context;Ljava/lang/String;)Ljava/lang/String;",
        contexto().object(), cadena(texto).object<jstring>()).toString();
    if (QJniEnvironment().checkAndClearExceptions())
        return QStringLiteral("excepción");
    return error;
}

void actualizarServicio(const QString &titulo, const QString &texto, int progreso)
{
    QJniObject::callStaticMethod<void>("com/sebastian/androidmanager/ServicioTarea", "actualizar",
                                       "(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;I)V",
                                       contexto().object(), cadena(titulo).object<jstring>(),
                                       cadena(texto).object<jstring>(), jint(progreso));
    QJniEnvironment().checkAndClearExceptions();
}

void avisarFinTarea(int id, const QString &titulo, const QString &texto)
{
    QJniObject::callStaticMethod<void>("com/sebastian/androidmanager/ServicioTarea", "avisarFin",
                                       "(Landroid/content/Context;ILjava/lang/String;Ljava/lang/String;)V",
                                       contexto().object(), jint(id), cadena(titulo).object<jstring>(),
                                       cadena(texto).object<jstring>());
    QJniEnvironment().checkAndClearExceptions();
}

bool servicioVencido()
{
    const bool vencido = QJniObject::callStaticMethod<jboolean>("com/sebastian/androidmanager/ServicioTarea", "tomarVencido", "()Z");
    QJniEnvironment().checkAndClearExceptions();
    return vencido;
}

void programarRecordatorio(qint64 ultimoRespaldoMs, int dias)
{
    QJniObject::callStaticMethod<void>("com/sebastian/androidmanager/Recordatorio", "programar",
                                       "(Landroid/content/Context;JI)V", contexto().object(),
                                       jlong(ultimoRespaldoMs), jint(dias));
    QJniEnvironment().checkAndClearExceptions();
}

QString paginaPedida()
{
    return {};    // la notificación abre la actividad de Kotlin, que lee el «pagina» del intent ella misma
}

void detenerServicio()
{
    QJniObject::callStaticMethod<void>("com/sebastian/androidmanager/ServicioTarea", "detener",
                                       "(Landroid/content/Context;)V", contexto().object());
    QJniEnvironment().checkAndClearExceptions();
}

}
