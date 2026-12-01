#include "Puente.h"

#include <QAbstractItemModel>
#include <QCoreApplication>
#include <QHash>
#include <QJniEnvironment>
#include <QJniObject>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QMetaMethod>
#include <QMetaProperty>
#include <QPointer>
#include <QThread>
#include <QTimer>

#include <array>
#include <functional>
#include <jni.h>

namespace puente {

namespace {

QHash<QString, QPointer<QObject>> objetos;
QHash<const QObject *, QString> nombres;
QStringList orden;           // para mandar todo en el mismo orden en que se registró
bool estaListo = false;

void enviar(const QJsonObject &mensaje)
{
    const QString texto = QString::fromUtf8(QJsonDocument(mensaje).toJson(QJsonDocument::Compact));
    QJniObject::callStaticMethod<void>("com/sebastian/androidmanager/Puente", "evento", "(Ljava/lang/String;)V",
                                       QJniObject::fromString(texto).object<jstring>());
    QJniEnvironment().checkAndClearExceptions();
}

QJsonValue aJson(const QVariant &v)
{
    if (!v.isValid())
        return QJsonValue();
    if (v.metaType().flags() & QMetaType::PointerToQObject) {
        QObject *o = v.value<QObject *>();
        return o && nombres.contains(o) ? QJsonValue(nombres.value(o)) : QJsonValue();
    }
    return QJsonValue::fromVariant(v);
}

// Un modelo como lista de objetos {rol: valor} (solo los roles propios, desde Qt::UserRole)
QJsonArray filasDe(QAbstractItemModel *modelo)
{
    QJsonArray filas;
    const QHash<int, QByteArray> roles = modelo->roleNames();
    for (int f = 0; f < modelo->rowCount(); ++f) {
        const QModelIndex indice = modelo->index(f, 0);
        QJsonObject fila;
        for (auto it = roles.cbegin(); it != roles.cend(); ++it)
            if (it.key() >= Qt::UserRole)
                fila.insert(QString::fromUtf8(it.value()), aJson(modelo->data(indice, it.key())));
        filas.append(fila);
    }
    return filas;
}

QJsonObject propiedades(QObject *o, const QList<int> &indices)
{
    const QMetaObject *mo = o->metaObject();
    QJsonObject p;
    for (int i : indices) {
        const QMetaProperty propiedad = mo->property(i);
        p.insert(QString::fromLatin1(propiedad.name()), aJson(propiedad.read(o)));
    }
    return p;
}

QJsonObject todas(QObject *o)
{
    QList<int> indices;
    for (int i = QObject::staticMetaObject.propertyCount(); i < o->metaObject()->propertyCount(); ++i)
        indices.append(i);
    QJsonObject p = propiedades(o, indices);
    if (auto *modelo = qobject_cast<QAbstractItemModel *>(o))
        p.insert(QStringLiteral("filas"), filasDe(modelo));
    return p;
}

// Escucha cualquier señal (con sus argumentos) sin saber su firma de antemano: la misma técnica que
// QSignalSpy (se conecta a un método «virtual» que se atiende en qt_metacall)
class Espia : public QObject
{
public:
    Espia(QObject *emisor, const QMetaMethod &senal, std::function<void(void **)> alEmitir)
        : QObject(emisor), alEmitir(std::move(alEmitir))
    {
        QMetaObject::connect(emisor, senal.methodIndex(), this, QObject::staticMetaObject.methodCount(),
                             Qt::DirectConnection, nullptr);
    }

    int qt_metacall(QMetaObject::Call llamada, int id, void **argumentos) override
    {
        id = QObject::qt_metacall(llamada, id, argumentos);
        if (id < 0)
            return id;
        if (llamada == QMetaObject::InvokeMetaMethod) {
            if (id == 0)
                alEmitir(argumentos);
            --id;
        }
        return id;
    }

private:
    std::function<void(void **)> alEmitir;
};

// Llamar a una función o cambiar una propiedad (en el hilo de Qt)
QJsonObject ejecutar(const QJsonObject &pedido)
{
    const QString nombre = pedido.value(QLatin1String("o")).toString();
    QObject *o = objetos.value(nombre);
    if (!o)
        return {{QStringLiteral("error"), QStringLiteral("no hay un objeto «%1»").arg(nombre)}};
    const QMetaObject *mo = o->metaObject();

    if (pedido.contains(QLatin1String("w"))) {
        const QString clave = pedido.value(QLatin1String("w")).toString();
        const int i = mo->indexOfProperty(clave.toUtf8().constData());
        if (i < 0)
            return {{QStringLiteral("error"), QStringLiteral("%1 no tiene la propiedad «%2»").arg(nombre, clave)}};
        const QMetaProperty propiedad = mo->property(i);
        QVariant valor = pedido.value(QLatin1String("v")).toVariant();
        if (valor.metaType() != propiedad.metaType() && !valor.convert(propiedad.metaType()))
            return {{QStringLiteral("error"), QStringLiteral("valor no válido para %1.%2").arg(nombre, clave)}};
        propiedad.write(o, valor);
        return {{QStringLiteral("r"), true}};
    }

    const QByteArray metodo = pedido.value(QLatin1String("m")).toString().toUtf8();
    const QJsonArray argumentos = pedido.value(QLatin1String("a")).toArray();
    for (int i = 0; i < mo->methodCount(); ++i) {
        const QMetaMethod m = mo->method(i);
        if (m.name() != metodo || m.parameterCount() != argumentos.size() || m.parameterCount() > 10
            || (m.methodType() != QMetaMethod::Method && m.methodType() != QMetaMethod::Slot))
            continue;
        std::array<void *, 11> punteros{};
        QVariant resultado;
        if (m.returnMetaType().isValid() && m.returnMetaType().id() != QMetaType::Void) {
            resultado = QVariant(m.returnMetaType());
            punteros[0] = resultado.data();
        }
        QVariantList valores;
        for (int k = 0; k < argumentos.size(); ++k) {
            QVariant v = argumentos.at(k).toVariant();
            const QMetaType tipo = m.parameterMetaType(k);
            if (v.metaType() != tipo && !v.convert(tipo))
                v = QVariant(tipo);
            valores.append(v);
        }
        for (int k = 0; k < valores.size(); ++k)
            punteros[k + 1] = valores[k].data();
        QMetaObject::metacall(o, QMetaObject::InvokeMetaMethod, i, punteros.data());
        return {{QStringLiteral("r"), aJson(resultado)}};
    }
    return {{QStringLiteral("error"), QStringLiteral("%1 no tiene la función «%2» con %3 argumentos")
                                          .arg(nombre, QString::fromUtf8(metodo)).arg(argumentos.size())}};
}

} // namespace

void registrar(const QString &nombre, QObject *objeto)
{
    if (!objeto || nombres.contains(objeto))
        return;
    objetos.insert(nombre, objeto);
    nombres.insert(objeto, nombre);
    orden.append(nombre);
    const QMetaObject *mo = objeto->metaObject();

    // Propiedades: se agrupan por la señal que avisa que cambiaron
    QHash<int, QList<int>> porSenal;
    for (int i = QObject::staticMetaObject.propertyCount(); i < mo->propertyCount(); ++i) {
        const QMetaProperty propiedad = mo->property(i);
        if (propiedad.hasNotifySignal())
            porSenal[propiedad.notifySignalIndex()].append(i);
        // Objetos colgados de una propiedad constante (Videos.descargados, Videos.pistas)
        if (propiedad.isConstant() && (propiedad.metaType().flags() & QMetaType::PointerToQObject)) {
            QObject *hijo = propiedad.read(objeto).value<QObject *>();
            if (hijo)
                registrar(nombre + u'.' + QString::fromLatin1(propiedad.name()), hijo);
        }
    }
    for (auto it = porSenal.cbegin(); it != porSenal.cend(); ++it) {
        const QList<int> indices = it.value();
        new Espia(objeto, mo->method(it.key()), [objeto, indices](void **) {
            if (estaListo)
                enviar({{QStringLiteral("t"), QStringLiteral("p")}, {QStringLiteral("o"), nombres.value(objeto)},
                        {QStringLiteral("p"), propiedades(objeto, indices)}});
        });
    }

    // Las demás señales de la clase (avisar, pedirEleccion, lineaConsola…), con sus argumentos
    for (int i = mo->methodOffset(); i < mo->methodCount(); ++i) {
        const QMetaMethod senal = mo->method(i);
        if (senal.methodType() != QMetaMethod::Signal || porSenal.contains(i))
            continue;
        new Espia(objeto, senal, [objeto, senal](void **argumentos) {
            if (!estaListo)
                return;
            QJsonArray a;
            for (int k = 0; k < senal.parameterCount(); ++k)
                a.append(aJson(QVariant(senal.parameterMetaType(k), argumentos[k + 1])));
            enviar({{QStringLiteral("t"), QStringLiteral("s")}, {QStringLiteral("o"), nombres.value(objeto)},
                    {QStringLiteral("s"), QString::fromLatin1(senal.name())}, {QStringLiteral("a"), a}});
        });
    }

    // Modelos: cualquier cambio manda todas las filas de nuevo (son listas cortas), una vez por vuelta
    if (auto *modelo = qobject_cast<QAbstractItemModel *>(objeto)) {
        auto *pendiente = new QTimer(modelo);
        pendiente->setSingleShot(true);
        pendiente->setInterval(0);
        QObject::connect(pendiente, &QTimer::timeout, modelo, [modelo] {
            if (estaListo)
                enviar({{QStringLiteral("t"), QStringLiteral("p")}, {QStringLiteral("o"), nombres.value(modelo)},
                        {QStringLiteral("p"), QJsonObject{{QStringLiteral("filas"), filasDe(modelo)}}}});
        });
        const auto avisar = [pendiente] { pendiente->start(); };
        QObject::connect(modelo, &QAbstractItemModel::modelReset, pendiente, avisar);
        QObject::connect(modelo, &QAbstractItemModel::rowsInserted, pendiente, avisar);
        QObject::connect(modelo, &QAbstractItemModel::rowsRemoved, pendiente, avisar);
        QObject::connect(modelo, &QAbstractItemModel::rowsMoved, pendiente, avisar);
        QObject::connect(modelo, &QAbstractItemModel::dataChanged, pendiente, avisar);
        QObject::connect(modelo, &QAbstractItemModel::layoutChanged, pendiente, avisar);
    }
}

void listo()
{
    estaListo = true;
    for (const QString &nombre : std::as_const(orden))
        if (QObject *o = objetos.value(nombre))
            enviar({{QStringLiteral("t"), QStringLiteral("p")}, {QStringLiteral("o"), nombre}, {QStringLiteral("p"), todas(o)}});
    enviar({{QStringLiteral("t"), QStringLiteral("listo")}});
}

} // namespace puente

// Pedido de Kotlin: se ejecuta en el hilo de Qt y se espera la respuesta (las funciones solo arrancan
// cosas o leen datos: no bloquean)
extern "C" JNIEXPORT jstring JNICALL Java_com_sebastian_androidmanager_Puente_nativoPedir(JNIEnv *env, jclass, jstring jpedido)
{
    const jchar *caracteres = env->GetStringChars(jpedido, nullptr);
    const QString texto = QString::fromUtf16(reinterpret_cast<const char16_t *>(caracteres), env->GetStringLength(jpedido));
    env->ReleaseStringChars(jpedido, caracteres);

    QJsonObject respuesta;
    QCoreApplication *app = QCoreApplication::instance();
    if (!app || !puente::estaListo) {
        respuesta = {{QStringLiteral("error"), QStringLiteral("la lógica todavía no arrancó")}};
    } else {
        const QJsonObject pedido = QJsonDocument::fromJson(texto.toUtf8()).object();
        if (QThread::currentThread() == app->thread())
            respuesta = puente::ejecutar(pedido);
        else
            QMetaObject::invokeMethod(app, [&respuesta, &pedido] { respuesta = puente::ejecutar(pedido); },
                                      Qt::BlockingQueuedConnection);
    }
    const QString salida = QString::fromUtf8(QJsonDocument(respuesta).toJson(QJsonDocument::Compact));
    return env->NewString(reinterpret_cast<const jchar *>(salida.utf16()), jsize(salida.size()));
}
