# DoorBellus: instrucciones para Claude

## Qué es
Cliente SIP moderno y minimalista para porteros con vídeo, escrito desde cero
(sin heredar la app de Linphone). Sustituye al uso de Wadophone (fork de Linphone,
en `../wadophone-android`) para el portero del usuario.

Lee antes de trabajar:
- `docs/ARCHITECTURE.md`: decisiones técnicas y su porqué.
- `docs/ROADMAP.md`: fases y estado.

## Contexto del usuario
- Habla español: responde en español.
- Portero **Dahua VTO** registrado en un **Asterisk propio, no accesible desde
  internet**. Hoy abre la puerta por DTMF; quiere también HTTP y desde Asterisk.
- Prioridad: Android. iPhone más adelante (requiere push).
- El usuario prueba en sus dispositivos y con el portero real: Claude no tiene
  acceso a su red. Trabajar en ciclos: compilar → el usuario prueba → logs.
- Claude no puede hacer `git push` desde este PC (sin credenciales de GitHub):
  hacer commits locales y que el usuario haga el push.

## Decisiones fijadas (no re-litigar sin motivo nuevo)
- Kotlin + Jetpack Compose + Material 3.
- Motor: PJSIP (pjsua2) detrás de una interfaz propia; plan B: núcleo de liblinphone.
- Licencia GPL-3.0.
- Recepción de llamadas: fase 1 servicio en primer plano; fase 2 pasarela de push
  (también habilita iPhone). Diseñar desde ya para que el push encaje sin rehacer.
- Vídeo antes de descolgar (early media) es el requisito nº 1, solo para porteros
  configurados.
- Apertura de puerta: DTMF / HTTP / Asterisk, intercambiables por portero.

## Reglas del proyecto
- Versiones de dependencias **exactas**, nunca rangos (`+`).
- Secretos fuera del repo: `keystore.properties`, `*.jks`, `*.keystore`,
  `local.properties`, credenciales de porteros.
- No usar marcas de terceros (Dahua, etc.) en el nombre, icono o ficha de Play.

## Entorno de compilación (este PC, Linux)
- Android SDK en `~/Android/Sdk` (instalado para Wadophone). compileSdk 37.1.
- JDK 17 del sistema. Gradle 9.6.0 (wrapper), AGP 9.2.1 con Kotlin integrado, Kotlin 2.4.0.
- `applicationId` = `io.github.isatten.doorbellus` (permanente). Debug añade `.debug`.
- Firma de release: clave de subida en `~/keystores/doorbellus/doorbellus-upload.jks`
  (alias `doorbellus-upload`), leída desde `keystore.properties` en la raíz (no se
  sube). Sin ese fichero la release sale sin firmar.
- Compilar: `./gradlew assembleDebug` / `./gradlew assembleRelease`.
