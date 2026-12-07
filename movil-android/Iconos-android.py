#!/usr/bin/env python3
# Pasa los íconos de trazo (SVG de iconos/ y de ../comun/ui/iconos) a VectorDrawable de Android, para la
# interfaz en Kotlin (app/src/main/res/drawable/ic_<nombre>.xml). Se pintan blancos: Compose les pone el color
# (Icon(tint = …)). Solo entiende lo que usan esos íconos: <path>, <circle> y <rect>, con viewBox 24×24.
#   ./Iconos-android.py            convierte los de la lista USADOS
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

AQUI = Path(__file__).resolve().parent                        # movil-android/
RAIZ = AQUI.parent                                            # la raíz del repo (para las rutas que se muestran)
ORIGENES = [AQUI / "iconos", AQUI.parent / "comun/ui/iconos"]   # los de la app ganan sobre los comunes
DESTINO = AQUI / "app/src/main/res/drawable"
USADOS = """abrir aviso borrar cerrar descargar desplegar error escudo falla juego libro listo luna menu musica
paquete pegar punto regalo reloj respaldo servidor siguiente sol video volver""".split()


def numero(texto):
    return float(re.sub(r"[^0-9.\-]", "", texto))


def a_ruta(elemento):
    etiqueta = elemento.tag.split("}")[-1]
    a = elemento.attrib
    if etiqueta == "path":
        return a["d"]
    if etiqueta == "circle":
        cx, cy, r = numero(a["cx"]), numero(a["cy"]), numero(a["r"])
        return f"M{cx - r:g},{cy:g}a{r:g},{r:g} 0 1,0 {2 * r:g},0a{r:g},{r:g} 0 1,0 {-2 * r:g},0z"
    if etiqueta == "rect":
        x, y, w, h = (numero(a.get(k, "0")) for k in ("x", "y", "width", "height"))
        rx = numero(a.get("rx", a.get("ry", "0")))
        if rx <= 0:
            return f"M{x:g},{y:g}h{w:g}v{h:g}h{-w:g}z"
        return (f"M{x + rx:g},{y:g}h{w - 2 * rx:g}a{rx:g},{rx:g} 0 0 1 {rx:g},{rx:g}v{h - 2 * rx:g}"
                f"a{rx:g},{rx:g} 0 0 1 {-rx:g},{rx:g}h{-(w - 2 * rx):g}a{rx:g},{rx:g} 0 0 1 {-rx:g},{-rx:g}"
                f"v{-(h - 2 * rx):g}a{rx:g},{rx:g} 0 0 1 {rx:g},{-rx:g}z")
    raise ValueError(f"no sé convertir <{etiqueta}>")


def convertir(svg):
    raiz = ET.parse(svg).getroot()
    base = {k: raiz.attrib.get(k) for k in ("fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin")}
    caja = raiz.attrib.get("viewBox", "0 0 24 24").split()
    lineas = ['<?xml version="1.0" encoding="utf-8"?>',
              f'<!-- Generado por Iconos-android.py desde {svg.relative_to(RAIZ)}: no editar a mano -->',
              '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
              '    android:width="24dp" android:height="24dp"',
              f'    android:viewportWidth="{caja[2]}" android:viewportHeight="{caja[3]}">']
    for elemento in raiz.iter():
        if elemento.tag.split("}")[-1] not in ("path", "circle", "rect"):
            continue
        estilo = dict(base)
        estilo.update({k: v for k, v in elemento.attrib.items() if k in estilo})
        atributos = [f'android:pathData="{a_ruta(elemento)}"']
        relleno = estilo.get("fill")
        if relleno and relleno != "none":
            atributos.append('android:fillColor="#FFFFFFFF"')
        trazo = estilo.get("stroke")
        if trazo and trazo != "none":
            atributos += ['android:strokeColor="#FFFFFFFF"',
                          f'android:strokeWidth="{estilo.get("stroke-width") or "1"}"',
                          f'android:strokeLineCap="{estilo.get("stroke-linecap") or "butt"}"',
                          f'android:strokeLineJoin="{estilo.get("stroke-linejoin") or "miter"}"']
        lineas.append("    <path " + "\n        ".join(atributos) + " />")
    lineas.append("</vector>")
    return "\n".join(lineas) + "\n"


def main():
    DESTINO.mkdir(parents=True, exist_ok=True)
    faltan = []
    for nombre in USADOS:
        svg = next((o / f"{nombre}.svg" for o in ORIGENES if (o / f"{nombre}.svg").exists()), None)
        if svg is None:
            faltan.append(nombre)
            continue
        (DESTINO / f"ic_{nombre}.xml").write_text(convertir(svg), encoding="utf-8")
    if faltan:
        sys.exit("Faltan íconos: " + ", ".join(faltan))
    print(f"{len(USADOS)} íconos en {DESTINO.relative_to(RAIZ)}")


if __name__ == "__main__":
    main()
