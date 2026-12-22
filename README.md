### TERO · AG Electrónica · DOCTOR4-ROBOT 1.4.0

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

#### APK privado con la clave integrada (versión 1.4.0, código 9)

En el entorno autorizado, desde la raíz del clon, con Bash, Python 3, Git y las herramientas anteriores:

```bash
./scripts/build_release.sh "$HOME/tero-private"
```

El script compila el último commit (`HEAD`), no los cambios pendientes. Usa un directorio temporal privado fuera del clon y lee la clave de NVIDIA del almacén de secretos del entorno. Solo la pasa al proceso de compilación mediante `TERO_EMBED_NVIDIA_KEY`. Ejecuta las pruebas JVM y produce `app-debug.apk`, `app-release.apk` y los informes XML en la carpeta de salida. Por defecto usa el almacén de prueba `$HOME/sign/test.jks`, alias `prueba` y contraseña de `$HOME/sign/pass`. Para otra firma, configura las cuatro variables `TERO_*` de firma descritas arriba. La firma de prueba no es de producción. Una actualización requiere la misma firma que la aplicación instalada.

**La clave embebida es extraíble del APK**, incluso con R8. Protege ambas variantes y el equipo de compilación. No subas estos APK a un repositorio público, al PR ni a artefactos públicos. La mejora recomendada es un proxy autenticado propio que mantenga la clave en el servidor. El script no modifica GitHub Actions. El workflow heredado aún puede inyectar una clave en los assets; no distribuyas sus APK. El parche `docs/ci-build-apk.patch` sigue pendiente de aplicación por un administrador autorizado.

#### Preparación por el técnico, antes de exponer el robot al público

1. En el primer inicio supervisado, concede el micrófono y crea un PIN único de 6 a 12 dígitos. No hay PIN de fábrica. No dejes que un cliente realice este paso. Al borrar los datos se pierde el aprovisionamiento. Después de cinco fallos el acceso se bloquea un minuto.
2. En la versión con clave integrada no tienes que pegarla. El panel muestra **Clave integrada en la app**. Para reemplazarla, usa **Sustituir clave** y **Guardar clave**. Una clave no vacía guardada en el panel tiene prioridad sobre la integrada, incluso después de actualizar. Si no existe ninguna clave, se puede registrar desde el panel. La compilación normal sin la variable de integración no incorpora una clave en BuildConfig.
3. El PIN y la sustitución local se almacenan con `EncryptedSharedPreferences` y Android Keystore. Usa **Cambiar PIN** para rotarlo. El acceso desbloqueado caduca en dos minutos. Configura la sucursal, el modelo y la escucha antes de cerrar el panel.
4. Para bloqueo real, el administrador del equipo debe incluir `com.agelectronica.doctor4assistant` en la lista permitida de Lock Task. Si ya hay administración corporativa, usa esa consola. Solo en un dispositivo dedicado, autorizado y apto para aprovisionamiento (sin cuentas ni otro propietario), se puede designar a TERO como propietario tras instalar la versión definitiva:

```bash
adb shell dpm set-device-owner com.agelectronica.doctor4assistant/.ui.KioskAdmin
```

Este cambio da control administrativo persistente y puede requerir restablecer el equipo para retirarlo. No lo hagas sin un plan de recuperación. Al volver a abrir la app comprueba **Kiosco bloqueado** en el panel, prueba Inicio y Recientes y desactiva la depuración USB antes de dejar el robot al público. Sin autorización solo hay modo inmersivo, no bloqueo. Para salir: engrane → PIN → **Salir del kiosco**. Esto no revoca la propiedad.

#### Voz, catálogo y configuración

`app/src/main/assets/config/ai_config.json` fija `maxTokens` en 420. Modelo inicial: `nvidia/nemotron-3-ultra-550b-a55b`; alternativas: `nvidia/nemotron-3.5-lightning-30b-a3b` y `nvidia/nemotron-3.5-super-vl-120b-a12b`. Una selección explícita previa del panel se respeta. Ante 401, 403, 404 o 410 se cambia al siguiente modelo sin repetir ninguno en un turno. El registro `TERO.NIM` indica el modelo solicitado y el conectado. Un cambio de modelo no soluciona una clave inválida para toda la cuenta. Su disponibilidad depende del proveedor. La ficha de sucursal está en `sucursal_config.json` o en el panel local.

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

#### Validación en dispositivo

El diagnóstico de origen (modelo, catálogo local o error de red) dura ocho segundos y solo aparece en debug. Esta variante permite captura de pantalla: no grabes el aprovisionamiento. Release conserva la protección contra capturas. La compilación privada comprueba el formato de la clave y el DEX principal de ambas variantes; no valida permisos de servicio ni conectividad. No distribuyas públicamente los binarios.
