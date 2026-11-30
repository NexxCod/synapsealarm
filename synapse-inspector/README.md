# Synapse Inspector para Android

Monitorea búsquedas de **Exámenes Generales** y **Mis exámenes por dictar**
en Synapse. La sesión se inicia en la página oficial desde la aplicación.

## Uso

1. Abre **Synapse** e inicia sesión.
2. Aplica filtros en el listado oficial y selecciona **Guardar búsqueda**.
3. En **Monitores**, configura el intervalo, la prioridad y los avisos de cada
   búsqueda. En **Opciones** puedes editar filtros y exclusiones, probar una
   búsqueda y consultar su historial.
4. Usa **Perfiles de turno** para activar varias búsquedas con una fecha de
   inicio y reglas de fecha por búsqueda. Al activar el monitoreo con la pantalla
   apagada, Android muestra la acción **Finalizar turno**.
5. Usa **Más → Respaldo** para exportar o importar búsquedas y perfiles.

La primera revisión completa fija la referencia para los avisos. La app
revisa hasta 100 páginas por búsqueda y conserva la referencia anterior si la
revisión queda incompleta. Los respaldos exportan la configuración de los
monitores y perfiles. Las referencias de exámenes vistos permanecen en el
dispositivo.

## Compilar

Con JDK 17, Gradle 8.9 y Android SDK 35, ejecuta desde esta carpeta:

```sh
gradle :app:assembleDebug
```

La APK se genera en `app/build/outputs/apk/debug/app-debug.apk`. El workflow
**Compilar Synapse Inspector** genera el mismo tipo de artefacto en GitHub
Actions.

En Termux, con JDK 17, Python, AAPT2, D8, apksigner y el `android.jar` de API 35:

```sh
bash build-android.sh
```

El script busca el SDK en `~/android-sdk/platforms/android-35/android.jar`.
Puedes indicar otra ubicación con `ANDROID_JAR_OVERRIDE`. La APK y la clave
local de depuración se guardan en `native-build/`. Para actualizar una
instalación existente, compila con la misma clave con que se instaló.
