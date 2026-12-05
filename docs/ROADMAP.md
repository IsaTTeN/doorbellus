# Hoja de ruta

## Fase 0: preparación
- [ ] Crear el repositorio en GitHub y subir esta carpeta.
- [ ] Decidir el **identificador de la app** (`applicationId`), que es permanente
      en Google Play. Opciones: `com.doorbellus.app` si se registra el dominio,
      o `io.github.<usuario>.doorbellus`.
- [ ] Reunir datos del portero:
  - [ ] Modelo exacto y versión de firmware del Dahua.
  - [ ] Configuración de su extensión en Asterisk (`pjsip.conf`/`sip.conf`,
        códecs permitidos, DTMF mode).
  - [ ] Código DTMF de apertura.
  - [ ] Una **captura SIP** de una llamada del portero (p. ej. `sngrep` en el
        Asterisk, guardada como `.pcap`), para ver qué SDP y códecs ofrece.
- [ ] Nueva clave de firma solo para DoorBellus (no reutilizar la de Wadophone),
      con copia de seguridad.

## Fase 1: prototipo técnico (spike)
Objetivo: demostrar que el motor funciona con el Dahua antes de diseñar la UI.
- [ ] Proyecto Android base (Kotlin, Compose, Gradle con versiones fijadas).
- [ ] Integrar PJSIP (pjsua2) para Android.
- [ ] Registrar una cuenta SIP contra el Asterisk.
- [ ] Recibir la llamada del portero y **mostrar el vídeo antes de descolgar**.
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
