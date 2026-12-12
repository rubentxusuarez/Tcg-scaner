# TCG Lens

**Creado por Rubén (Rubentxu)** · rubentxusuarez@gmail.com · © 2026 · Todos los derechos reservados (ver [LICENSE](LICENSE)).

App Android para escanear cartas de TCG con la cámara, al estilo de ManaBox.

Juegos soportados:

| Juego | Cómo se reconoce | Datos / precios |
|---|---|---|
| Magic: The Gathering | Código de edición + número (abajo a la izquierda) o nombre | Scryfall (precios en €) |
| One Piece | Código de carta, p. ej. `OP01-001` | optcgapi.com (precio de mercado en $) |
| Disney Lorcana | Línea inferior `12/204 • EN • 3` | Lorcast (precios en $) |
| Riftbound | Código inferior, p. ej. `OGN • 001/298` | Riftcodex (sin precios) |
| Dragon Ball Fusion World | Código de carta, p. ej. `FB01-001` | Lista oficial de Bandai (sin precios) |

## Funciones

- **Inicio**: valor total de la colección (con lo que ha subido o bajado desde que añadiste las cartas), últimas cartas añadidas, ediciones y mazos.
- **Buscar**: cartas por nombre o código, y exploración de **ediciones** con todas sus cartas, ordenables por número, precio o nombre.
- **Ficha de carta**: imagen, texto, precios Normal/Foil por tienda, todas sus **versiones** y, en Magic, **legalidades y reglas**.
- **Colección** con **carpetas** (binders), valor por carpeta, vista cuadrícula o lista, mover cartas entre carpetas, actualizar precios y exportar a CSV.
- **Mazos**: crear mazos por juego y formato, añadir cartas buscando o desde tu colección, principal/banquillo/comandante, curva de coste, copiar o compartir la lista.
- **Escanear**: OCR en el propio móvil (ML Kit), modo **Auto**, foil, flash, elegir la carpeta destino y deshacer.

## Instalar

Cada vez que se sube un cambio a `main`, GitHub Actions compila el APK:

1. Ve a la pestaña **Releases** del repositorio (o **Actions → último build → Artifacts**).
2. Descarga `TCGLens.apk` en el móvil.
3. Ábrelo y permite "instalar apps de origen desconocido" si lo pide.

## Compilar en local

Abre el proyecto con Android Studio (JDK 17) y ejecuta `assembleDebug`.

## Autoría y licencia

TCG Lens es un proyecto personal de Rubén (Rubentxu). El código se publica para consulta y para las actualizaciones automáticas de la app; no se permite copiarlo, modificarlo ni redistribuirlo sin permiso del autor. Más detalles en [LICENSE](LICENSE).

No afiliado a Wizards of the Coast, Bandai, Ravensburger, Riot Games, Cardmarket ni CardTrader.
