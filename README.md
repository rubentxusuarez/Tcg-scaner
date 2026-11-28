# TCG Scanner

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

- Escaneo continuo con OCR en el propio móvil (ML Kit, sin Google Play Services).
- Modo **Auto**: añade la carta sola en cuanto la reconoce, para ir pasando cartas rápido.
- Selección de versión/variante cuando hay varias (p. ej. Parallel en One Piece).
- Foil, flash, deshacer la última carta.
- Colección guardada en el móvil, con cantidades y valor total.
- Búsqueda manual por nombre o código.
- Exportar la colección a CSV.

## Instalar

Cada vez que se sube un cambio a `main`, GitHub Actions compila el APK:

1. Ve a la pestaña **Releases** del repositorio (o **Actions → último build → Artifacts**).
2. Descarga `TCGScanner.apk` en el móvil.
3. Ábrelo y permite "instalar apps de origen desconocido" si lo pide.

## Compilar en local

Abre el proyecto con Android Studio (JDK 17) y ejecuta `assembleDebug`.
