# Hoja de ruta

## Fase 0: preparación
- [x] Crear el repositorio en GitHub y subir esta carpeta.
- [x] Decidir el **identificador de la app** (`applicationId`), que es permanente
      en Google Play: **`io.github.isatten.doorbellus`** (debug: `.debug`).
- [ ] Reunir datos del portero:
  - [x] Modelo exacto y versión de firmware del Dahua (VTO2311R-WP, V4.810).
  - [x] Configuración de su extensión en Asterisk (chan_pjsip, ulaw + h264, RFC 4733).
  - [x] Código DTMF de apertura (lo conoce el usuario; no va al repo).
  - [x] **Captura** de llamadas reales: ver [DOORBELL-DAHUA.md](DOORBELL-DAHUA.md).
        Resultado: el portero no manda vídeo SIP antes de descolgar.
  - [ ] Probar RTSP y `snapshot.cgi` del portero (también durante una llamada).
- [x] Nueva clave de firma solo para DoorBellus (no reutilizar la de Wadophone).
  - [ ] Copia de seguridad **fuera del PC** de `~/keystores/doorbellus/`.

## Fase 1: prototipo técnico (spike)
Objetivo: demostrar que el motor funciona con el Dahua antes de diseñar la UI.
- [x] Proyecto Android base (Kotlin, Compose, Gradle con versiones fijadas).
- [ ] Integrar PJSIP (pjsua2) para Android.
- [ ] Registrar una cuenta SIP contra el Asterisk.
- [ ] Vista RTSP del portero en Android (Media3/ExoPlayer RTSP): latencia y arranque.
- [ ] Recibir la llamada del portero y **mostrar el vídeo RTSP mientras suena**.
- [ ] Decidir: vídeo por RTSP también tras descolgar (motor SIP solo audio) o vídeo SIP.
- [ ] Contestar con audio bidireccional y buen manos libres (eco).
- [ ] Abrir la puerta por DTMF.

Si PJSIP no funciona bien con el Dahua, evaluar el plan B (núcleo de liblinphone).

## Fase 2: app usable (MVP)
- [ ] Servicio en primer plano para recibir llamadas con la app cerrada.
- [ ] Pantalla de llamada entrante a pantalla completa, también con el móvil bloqueado.
- [ ] Integración con Telecom / `ConnectionService`.
- [ ] Configuración de uno o varios porteros (cuenta SIP, extensión, método de apertura).
- [ ] Apertura por HTTP (Dahua) y desde Asterisk, además de DTMF.
- [ ] Historial de llamadas con foto (`snapshot.cgi`).
- [ ] Diseño visual definitivo e icono.

## Fase 3: publicación en Google Play
- [ ] Ficha de Play, capturas, política de privacidad.
- [ ] Justificación del servicio en primer plano y de los permisos.
- [ ] Instrucciones de acceso para revisores (Google necesitará poder probarla).

## Fase 4: extras
- [ ] Vista en directo de la cámara sin llamada (RTSP).
- [ ] Pasarela de push (FCM) en la red de casa.
- [ ] Notificación "Han llamado" con foto aunque estés fuera de casa.

## Fase 5: iPhone
- [ ] PushKit + CallKit usando la misma pasarela de push (APNs).
- [ ] Valorar Kotlin Multiplatform para compartir la lógica.
