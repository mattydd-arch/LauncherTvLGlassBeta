# Liquid Glass TV Launcher

Proyecto nativo para Android TV: Kotlin + Jetpack Compose, sin WebView. Pantalla frontal y alineada, sin rotación ni inclinación de tarjetas. Compatible con Android 8.0/API 26 o posterior.

## Abrir y ejecutar

1. Descomprime el ZIP y abre la carpeta `LiquidGlassTV` en Android Studio Ladybug o posterior.
2. Selecciona JDK 17 para Gradle. Instala Android SDK Platform 35. Sincroniza las dependencias (necesita conexión).
3. Ejecuta `app` en un emulador Android TV o un televisor con depuración habilitada.
4. Opcional: en Ajustes del launcher, selecciona **Elegir launcher predeterminado**. Algunos fabricantes bloquean o no exponen esta opción; no se modifica el sistema ni se desactiva el launcher original.

Desde terminal, con JDK 17 y Android SDK configurado:

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.liquidglass.tv/.MainActivity
```

En Windows utiliza `gradlew.bat`. El archivo `local.properties` es local a tu ordenador y Android Studio lo crea; no se incluye en la entrega.

## Funciones incluidas

- Dock flotante: Inicio, Buscar, Favoritos, Categorías/Juegos, Ajustes.
- Bienvenida con nombre y subtítulo editables. Saludo según hora local al renderizar la pantalla.
- Continuar viendo con tres tarjetas de demostración, texto y progreso. Al abrirlas se muestra un aviso, no se simula reproducción.
- Apps: consulta las actividades `LEANBACK_LAUNCHER`, carga iconos/nombres reales y abre sus intents. No usa `QUERY_ALL_PACKAGES`.
- Opción para incluir aplicaciones móviles. Estas pueden no funcionar bien con mando y pueden requerir ratón.
- Fijar/quitar favoritos y moverlos a izquierda/derecha. Favoritos aparecen primero; el resto queda en orden alfabético. Las preferencias persisten al reiniciar.
- Filtro de Juegos según metadatos de cada app; no todos los desarrolladores declaran esa categoría.
- Actualización al volver a la app y al instalar, eliminar o cambiar aplicaciones.
- Fondo personalizable mediante Storage Access Framework y permiso persistente; restauración de fondo. Sin permisos amplios de almacenamiento.
- Borde iluminado de foco, sin escalado ni desplazamiento de las tarjetas.

## Mando y foco

| Acción | Control |
| --- | --- |
| Mover foco | Cruceta |
| Abrir app/tarjeta | OK |
| Opciones de app | Mantener OK o botón Menú |
| De Apps a Continuar viendo | Arriba |
| De Continuar viendo a Apps | Abajo |
| Ir al dock | Izquierda desde la primera tarjeta |
| Volver del dock al contenido | Derecha |
| Cerrar diálogo / volver a Inicio desde filtros | Atrás |

El botón Menú es una alternativa para mandos que no transmiten correctamente una pulsación larga. En Inicio, Atrás conserva la app abierta para evitar salir accidentalmente. Los diálogos permiten recorrer los controles con el mando; editar texto depende del teclado en pantalla que suministre el dispositivo. No se pide ser administrador ni accesibilidad.

## Vidrio y compatibilidad

`Glass.kt` recorta cada panel, vuelve a dibujar el fondo en la misma posición y aplica blur solo a esa capa en Android 12/API 31+. Sobre ella añade tinte oscuro, iluminación diagonal y borde. El texto y los iconos permanecen nítidos. Esto no equivale a `Modifier.blur()` sobre el panel entero, que también emborronaría su contenido.

En Android 8–11 hay vidrio translúcido y borde, pero no desenfoque nativo. El blur puede ser costoso en dispositivos económicos: valida con perfiles de GPU a 1080p/4K y, para producción, considera generar y cachear una copia desenfocada del fondo al cambiarlo, en lugar de capas de blur por panel. No se afirma rendimiento de 60 fps sin mediciones en hardware real.

El lienzo lógico de 1280 × 720 se escala uniformemente y se centra. El diseño está optimizado para TV 16:9. `DISENO.md` contiene la cuadrícula. La tipografía también escala; ajustes extremos de accesibilidad requieren revisión visual específica.

## Fondo de referencia

La imagen aportada se usa como referencia visual de composición, no se redistribuye como recurso del proyecto. Se incluye un fondo de montañas generado con Canvas y un banner original. Puedes elegir tu propia imagen desde Ajustes, siempre que tengas derecho a usarla. Algunos TVs no traen selector de archivos: necesitarás uno compatible con Storage Access Framework o una integración de selección propia.

## Integrar historial real

`ContinueWatchingProvider` es el contrato de integración. Sustituye `DemoContinueWatchingProvider` en `LauncherScreen.kt` por un proveedor autorizado y entrega `WatchItem` con ID estable, título, plataforma, progreso y `packageName`/`deepLink` compatible. `openWatchItem()` limita el intent al paquete cuando se indica.

Este launcher **no puede leer automáticamente el historial privado de Netflix, Disney+, Prime Video ni otras apps**. Usa una API autorizada, datos propios o canales accesibles mediante un contrato documentado. La implementación actual tampoco lee `TvProvider`; las tarjetas tienen ilustraciones sintéticas, no pósteres reales. Si añades APIs de red, declara el permiso INTERNET y maneja errores/autenticación explícitamente.

## Estructura

- `MainActivity.kt`: actividad TV/Home, modo inmersivo y tema.
- `LauncherScreen.kt`: cuadrícula, filas, mando, búsqueda, ajustes y diálogos.
- `Glass.kt`: fondo y superficies con vidrio.
- `LauncherData.kt`: catálogo de apps, preferencias, favoritos y contrato de historial.
- `LauncherDataTest.kt`: pruebas de ordenación y límites de favoritos.
- `VERIFICACION.md`: resultados reales de las comprobaciones de esta entrega.

## Alcance

Base funcional para extender, no producto certificado para Play Store. No incluye telemetría, anuncios, cuentas, red, reproducción multimedia, gestión de licencias, publicación ni firma de producción. El manifest declara HOME y LEANBACK_LAUNCHER, pero cada fabricante determina si permite sustituir el launcher predeterminado. Mantén disponible el launcher original durante las pruebas.
