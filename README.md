# ClipEar

**Versión 1.0** — By. Narc Lopez

Copia texto en Facebook (o en las apps que habilites) y ClipEar lo lee en voz alta automáticamente. App ultra ligera: vistas XML nativas, sin librerías de terceros, `SharedPreferences` y `TextToSpeech` del sistema.

## Cómo funciona
1. El servicio de accesibilidad detecta la app en primer plano y el aviso de "texto copiado".
2. Si la app está en la lista permitida (Facebook y Facebook Lite por defecto), una Activity transparente lee el portapapeles.
3. Un `ForegroundService` lee el texto (con botones Pausar/Reanudar y Detener) y se cierra solo al terminar.

## Uso
1. Instala el APK desde **Releases**.
2. Abre ClipEar y activa **Accesibilidad** (Ajustes > Accesibilidad > ClipEar) y **Notificaciones**.
3. Elige voz, velocidad y tono, y toca **Probar voz**.

> En Android 13+ si el sistema bloquea el permiso de accesibilidad ("ajuste restringido"), abre Info de la app ClipEar > ⋮ > *Permitir ajustes restringidos*.

## Firma fija (para actualizar sin desinstalar)
El workflow firma con el keystore de estos **GitHub Secrets** (Settings > Secrets and variables > Actions):

| Secret | Contenido |
|---|---|
| `KEYSTORE_BASE64` | Tu `.jks` en base64 |
| `KEYSTORE_PASSWORD` | Contraseña del keystore |
| `KEY_ALIAS` | Alias de la clave |
| `KEY_PASSWORD` | Contraseña de la clave |

Crear el keystore y el base64:
```bash
keytool -genkeypair -v -keystore clipear.jks -alias clipear -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 clipear.jks   # copia la salida en KEYSTORE_BASE64
```

**Fallback:** si los secrets no existen, se usa `keystore/clipear-fallback.jks` (incluido en el repo), así la firma no cambia entre builds. Es público, por lo que no es seguro: configura tus secrets antes de distribuir la v1.0, porque cambiar de firma después obliga a desinstalar.

## Compilación y publicación
Cada push a `main` (o ejecución manual) compila `assembleRelease`, renombra el APK a `ClipEar-v<versionName>.apk` y lo publica **solo en GitHub Releases** (tag `v<versionName>`; si ya existe, reemplaza el APK). Para una nueva versión sube `versionCode` y `versionName` en `app/build.gradle.kts`.

Local: `gradle :app:assembleRelease` (JDK 17 + Android SDK 34).
