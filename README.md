# J.A.R.V.I.S. — Asistente IA Android en Modo Híbrido Gratuito

Aplicación nativa de Android (Kotlin) con interfaz HUD estilo Iron Man, voz continua, cámara en tiempo real, búsqueda en internet y control real entre aplicaciones.

## Funciones incluidas
- **Cerebro Híbrido Gratuito (sin pagar por uso intensivo):** conecta **Groq**, **Gemini** y **OpenRouter (`:free`)** en cascada automática. Si uno alcanza su límite gratuito, cambia solo al siguiente.
- **Voz ilimitada sin gastar cuota:** usa reconocimiento de voz y lectura en voz alta nativos de Android con **Modo Vivo** (conversación continua).
- **Cámara en tiempo real:** visor HUD sobre la cámara frontal/trasera + análisis instantáneo de lo que estás viendo.
- **Búsqueda en internet en tiempo real:** Google Search Grounding (en Gemini) + búsqueda web en vivo integrada (DuckDuckGo + Wikipedia) para Groq y OpenRouter.
- **Control entre aplicaciones:** abre cualquier app instalada, prepara y envía mensajes de WhatsApp (usando Accesibilidad), programa alarmas, busca en YouTube/Maps y ofrece una **burbuja flotante** sobre otras apps.

## Cómo compilar tu `.apk` GRATIS en GitHub (sin computadora potente)
1. Crea un repositorio nuevo en https://github.com/new (por ejemplo `jarvis-android`).
2. Sube todos los archivos de este ZIP **conservando las carpetas** (asegúrate de que exista `.github/workflows/build-apk.yml`).
3. En GitHub, entra a la pestaña **Actions**.
4. Verás el flujo **Compilar JARVIS APK** ejecutándose automáticamente (tarda ~3 minutos).
5. Cuando termine con palomita verde, entra a la ejecución y abajo en **Artifacts** descarga **`JARVIS-Android-APK`**.
6. Descomprime ese archivo en tu Android e instala **`app-debug.apk`**.
