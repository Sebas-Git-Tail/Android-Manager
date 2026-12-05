// Piezas de la interfaz propias de Android-Manager (las comunes están en comun-android/ui/Tema.kt).
package com.sebastian.androidmanager

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import com.sebastian.androidmanager.base.Objeto
import com.sebastian.comun.ui.Campo
import com.sebastian.comun.ui.TipoCampo

/** Campo atado a una propiedad de la lógica (como el `text: modelo.urls` + `onTextChanged` de QML). */
@Composable
fun CampoPropiedad(objeto: Objeto, clave: String, etiqueta: String, modifier: Modifier = Modifier,
                   tipo: TipoCampo = TipoCampo.Texto, lineas: Int = 1, habilitado: Boolean = true,
                   foco: FocusRequester? = null) {
    Campo(objeto.texto(clave), { objeto.poner(clave, it) }, etiqueta, modifier, tipo, lineas, habilitado, foco)
}
