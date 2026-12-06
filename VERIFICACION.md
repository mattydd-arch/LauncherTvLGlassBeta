# Verificación de la entrega

## Comprobaciones realizadas

- Gradle Wrapper 8.9 ejecutado correctamente con JDK 17.
- Los cuatro archivos Kotlin de producción, el archivo de pruebas y los tres scripts Gradle Kotlin se analizaron con el parser de Kotlin 2.0.21: sin errores de sintaxis.
- XML del manifest, tema e icono: bien formado.
- Recursos de icono y banner presentes; banner PNG de 320 × 180.
- Manifest con entradas HOME/DEFAULT y LEANBACK_LAUNCHER; sin permisos de acceso total a paquetes o almacenamiento.
- Fuentes revisadas: no hay llamadas a rotación, inclinación ni perspectiva.
- Ocho aserciones sobre ordenación de favoritos, movimiento y límites: compiladas y ejecutadas con Kotlin 2.0.21, todas correctas. Se probaron las funciones originales extraídas sin cambios en un arnés JVM aislado con un modelo mínimo; esto no equivale a ejecutar la suite Android/Gradle del proyecto.
- ZIP revisado para excluir cachés, herramientas, rutas locales, claves y resultados temporales.

## Limitaciones de esta verificación

**No se ha completado `assembleDebug` ni `testDebugUnitTest`. No hay APK verificado.** La descarga del SDK Android quedó incompleta y el intento de resolución/compilación Gradle superó el tiempo disponible. El parser verifica sintaxis, no tipos ni compatibilidad de todas las APIs. Los tests JUnit se incluyen para ejecutarlos desde Android Studio, pero no se reportan como ejecutados.

No se realizó prueba visual en emulador, prueba de mando físico, selección real de launcher HOME, prueba de reproducción ni medición de rendimiento GPU. La implementación debe compilarse y validarse en tu entorno antes de considerarla lista para distribución.

## Lista de aceptación para Android Studio / TV

1. Sincronizar y ejecutar `:app:assembleDebug :app:testDebugUnitTest`.
2. Instalar en Android TV API 26 y API 31+; confirmar fallback y blur, respectivamente.
3. Recorrer todas las tarjetas y diálogos con cruceta, OK, pulsación larga, Menú y Atrás.
4. Verificar desplazamiento horizontal y foco al volver de una app externa.
5. Fijar dos apps, cambiarlas de orden, reiniciar y comprobar persistencia.
6. Probar filtro de favoritos, búsqueda sin resultados y categoría Juegos vacía.
7. Instalar/desinstalar una app visible y comprobar actualización del catálogo.
8. Cambiar fondo desde un proveedor de documentos con permisos persistentes, reiniciar y restaurarlo.
9. Probar un TV sin selector de documentos: debe mostrarse un aviso, no cerrarse la app.
10. Elegir HOME en un dispositivo que lo permita; mantener el launcher de fábrica como alternativa.
11. Revisar márgenes, texto y foco en 720p, 1080p, 4K y con escala de fuente aumentada.
12. Perfilar GPU/memoria con muchos iconos; cachear el fondo desenfocado si el dispositivo no mantiene la fluidez esperada.
