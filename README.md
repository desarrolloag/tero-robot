### TERO · AG Electrónica · DOCTOR4-ROBOT 1.3.0

Asistente de tienda en español de México para Android 10 (API 29), pantalla vertical de 27 pulgadas, ABI `arm64-v8a`. Kotlin, Compose, Hilt, SQLite FTS5, SSE de NVIDIA NIM y QR locales. El movimiento del robot sigue simulado en `StubRobotController`; la integración del chasis requiere el SDK del fabricante.

#### Compilación y firma

Usa JDK 17, SDK de Android con plataforma 34 y Build Tools 34.0.0. Define `ANDROID_HOME` o `sdk.dir` en `local.properties`. El wrapper fija Gradle 8.4 y verifica la distribución por SHA-256. `minSdk` 26; compilación y destino 34. El destino no impide instalar en API 29.

```bash
./gradlew testDebugUnitTest assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
```

Para producción, configura en el entorno protegido del proceso `TERO_STORE_FILE` (ruta absoluta al almacén fuera del repositorio), `TERO_STORE_PASSWORD`, `TERO_KEY_ALIAS` y `TERO_KEY_PASSWORD`. Usa la clave de firma del instalador anterior si es una actualización. No compartas el almacén, las contraseñas ni los archivos locales de Gradle.

```bash
./gradlew assembleRelease
apk=app/build/outputs/apk/release/app-release.apk
"$ANDROID_HOME/build-tools/34.0.0/apksigner" verify --verbose "$apk"
adb install -r "$apk"
```

La variante release usa R8 y exige firma. Conserva en privado `app/build/outputs/mapping/release/mapping.txt` junto a la versión distribuida. No instales un APK de prueba como propietario del equipo de tienda. Una firma distinta impide actualizar sobre la instalación existente.

#### Preparación por el técnico, antes de exponer el robot al público

1. En el primer inicio supervisado, concede el micrófono y crea un PIN único de 6 a 12 dígitos. No hay PIN de fábrica. No dejes que un cliente realice este paso. Al borrar los datos se pierde el aprovisionamiento. Después de cinco fallos el acceso se bloquea un minuto.
2. En el engrane, desbloquea el panel, introduce la clave de NVIDIA y pulsa **Guardar clave**. El PIN y la clave se guardan con `EncryptedSharedPreferences` respaldadas por Android Keystore. Ambos se sustituyen sin revelar su valor; el PIN se cambia con **Cambiar PIN**. Configura sucursal, modelo y escucha; cierra el panel. El acceso desbloqueado caduca en dos minutos.
3. Por defecto ni el flujo de CI ni los assets ni `BuildConfig` contienen credenciales. Solo para laboratorio, `TERO_EMBED_NVIDIA_KEY` permite inicializar `BuildConfig.NVIDIA_KEY` al compilar. **Esa variante sí deja la clave extraíble del binario** y en archivos de compilación: no uses esa variable para distribución. Prevalece la clave del panel. Rota cualquier clave usada en APK anteriores. Para evitar entregar el secreto al dispositivo, el siguiente paso es un proxy autenticado propio; no se presupone que exista.
4. Para bloqueo real, el administrador del equipo debe incluir `com.agelectronica.doctor4assistant` en la lista permitida de Lock Task. Si ya hay administración corporativa, usa esa consola. Solo en un dispositivo dedicado, autorizado y apto para aprovisionamiento (sin cuentas ni otro propietario), se puede designar a TERO como propietario tras instalar la versión definitiva:

```bash
adb shell dpm set-device-owner com.agelectronica.doctor4assistant/.ui.KioskAdmin
```

Este cambio da control administrativo persistente y puede requerir restablecer el equipo para retirarlo. No lo hagas sin un plan de recuperación. Al volver a abrir la app comprueba **Kiosco bloqueado** en el panel, prueba Inicio y Recientes y desactiva la depuración USB antes de dejar el robot al público. Sin autorización solo hay modo inmersivo, no bloqueo. Para salir: engrane → PIN → **Salir del kiosco**. Esto no revoca la propiedad.

#### Voz, catálogo y configuración

`app/src/main/assets/config/ai_config.json` fija `maxTokens` en 420. Modelo inicial: `nvidia/nemotron-3.5-lightning-30b-a3b`; alternativas configuradas ante 404/410: `nvidia/nemotron-3-ultra-550b-a55b` y `nvidia/nemotron-3.5-super-vl-120b-a12b`. Su disponibilidad depende del proveedor. La ficha de sucursal está en `sucursal_config.json` o en el panel local.

Se presentan hasta cinco candidatos numerados. `TurnPlan.resolve` toma referencias `[n]` de las primeras cuatro frases, con prioridad sobre el marcador final `MOSTRAR`. `NINGUNO` suprime las fichas; se ignoran duplicados e índices no válidos. Si faltan ambas señales, se usan los primeros tres candidatos en el orden original, también sin red. Es una recuperación de coincidencias locales, no una inferencia sobre la intención del modelo. La descripción breve del catálogo y la posición de cada ficha se generan juntas. El enlace usa `numParte` codificado. La respuesta informativa sin recomendaciones conserva el texto del modelo. Se recibe SSE pero se espera la validación antes de hablar: puede aumentar el tiempo hasta la primera palabra. Los motores pertenecen al proceso; al ir a segundo plano se cancela el turno, se cierra el micrófono y se limpia la conversación.

La sección institucional 7 siempre está presente. El mapa se limita a dos líneas relevantes, hasta doce categorías por línea. La prueba `PromptTest` mide caracteres del mensaje de sistema, no tokens facturados ni latencia de NVIDIA.

#### Regeneración del catálogo

El activo incluido contiene 41,089 registros y 41,089 códigos normalizados distintos; 17,621 tienen ruta y 5,405 descripciones terminan en `(FAMILIA)`. No equivalen a inventario disponible. Usa Python 3 con SQLite FTS5. Los insumos originales JSON (`RECORDS`: `NUM_PARTE`, `PARTE`, `CES`) y Excel del árbol no forman parte del repositorio.

```bash
python3 -m pip install -r requirements.txt
python3 scripts/build_catalog_db.py partes.json trabajo/base.db
python3 scripts/excel_tree_to_json.py arbol.xlsx trabajo/tree.json
python3 scripts/merge_tree_into_catalog.py trabajo/tree.json trabajo/base.db app/src/main/assets/knowledge
```

El primer paso genera una base intermedia, no la instales directamente. `--context archivo.txt` copia opcionalmente el contexto al directorio de la base intermedia. El último paso publica `catalog_prebuilt.db` y `mapa_productos.txt` mediante reemplazo individual, sin renombrado manual. Revisa los conteos, incrementa `versionCode` para refrescar la copia local aunque el tamaño no cambie y recompila.

#### Prueba de aceptación en la tienda

Comprueba el modelo y la conexión, voz es-MX, consulta `16SD`, pregunta por Jetson, compara el orden hablado con cada QR escaneado y prueba una consulta sin producto. Repite sin red, interrumpe una respuesta, envía la app a segundo plano en un entorno de ensayo, recrea la actividad y valida que no escuche fuera de pantalla y vuelva a responder. Verifica la salida por PIN y el bloqueo tras reiniciar la app. No sustituyas estas pruebas por las pruebas JVM.
