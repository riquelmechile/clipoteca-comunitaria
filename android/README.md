# Clipoteca Android A1

Prototipo de render local, no APK validado todavía. El módulo core es Kotlin JVM;
la app usa Compose y Media3 Transformer. El motor actual es **silencio** (ver
docs/android/A1_PROTOTIPO.md). No se debe interpretar su tiempo como rendimiento de TTS.

## Compilar

JDK 17, SDK Android platform 36, build tools 37.0.0, curl y sha256sum.
Desde la raíz:

```sh
cd android
chmod +x gradlew
./gradlew :core:test :app:assembleRelease
```

El bootstrap obtiene el JAR oficial de Gradle 9.9.3, valida SHA-256 y deja que
el wrapper valide la distribución con el hash fijado. No hay binarios
versionados. La tarea checkNoEspeak es finalizadora de assembleRelease:
inspecciona cada .so dentro del APK, falla con marcas prohibidas o ABI distinta.
Release usa R8 y firma de debug; no es una firma de distribución.

## Instalar y medir

```sh
adb install -r app/build/outputs/apk/release/app-release.apk
```

1. Abrir Clipoteca A1. Usar las tres escenas de ejemplo o editar narración/título.
2. Elegir biblioteca, video propio o foto propia. En videos puede indicar segundo
   inicial; si es demasiado corto, escoger otro medio. Para biblioteca no hay importación.
3. Renderizar. Se muestran etapas y se puede cancelar. En Android 10+ el resultado
   aparece en Movies/Clipoteca; en Android 8/9 se queda en almacenamiento privado
   de la app porque no se solicitan permisos de almacenamiento.
4. Reproducir en Resultado y compartir timings.json (no incluye texto, URI ni rutas).
5. En el Fold7, comparar pantalla plegada/desplegada y ejecución en segundo plano.
   Repetir tres veces en frío y con caché caliente, anotar temperatura y batería
   manualmente. No confundir el tiempo de silencio con voz real.
6. Medir voz informa de la indisponibilidad de Supertonic, no genera valores de prueba falsos.

Verificar el APK con apkanalyzer, zipalign -c -P 16 y dispositivo real.
No utilizar el prototipo como release de producción.
