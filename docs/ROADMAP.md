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
Modo híbrido (ver ARCHITECTURE.md), en tres pasos:
1. Vídeo RTSP
   - [x] Configuración del portero (IP, usuario, contraseña) y vista RTSP con
         Media3. Arranque: ~1,3 s substream, ~2,5 s 720p.
     Desde Finlandia por VPN: aceptable, el usuario descarta la foto previa.
   - [ ] (Opcional) Revisar el intervalo de imágenes clave (GOP) del portero.
2. PJSIP con audio
   - [x] Integrar PJSIP 2.18 (pjsua2) para Android, compilado ya con vídeo activado
         (`third_party/pjsip/build-android.sh` → módulo `:pjsip`).
   - [x] Motor `PjsipEngine`, pantalla de llamada, ajustes SIP y código DTMF.
   - [x] Registrar una cuenta SIP contra el Asterisk (extensión propia).
   - [x] Recibir la llamada del portero y mostrar el **RTSP mientras suena**.
   - [x] Contestar con audio bidireccional; manos libres sin eco apreciable.
   - [x] Abrir la puerta por DTMF (la coma es una pausa de 500 ms, como en Wadophone).
   - [x] Re-registrar al volver a la app o cambiar de red (salía 503 al volver).
   - [ ] "Contestado en otro teléfono": cerrar vídeo y pantalla al recibir CANCEL.
3. Vídeo SIP tras descolgar
   - [x] Vídeo H.264 de Asterisk tras contestar (solo recepción, cámara del móvil nunca
         abierta), con relevo RTSP → SIP al dibujarse la primera imagen. Probado por VPN:
         fluido, 720p. Tras NAT hay que enviar vídeo de relleno (barras de color).
   - [x] Relevo rápido: ~2 s de contestar a imagen SIP (4 s si toca esperar la imagen
         clave; GOP del portero = 50 a 25 fps). Barras de relleno a 10 fps para que
         Asterisk aprenda la dirección enseguida.
   - [x] Estabilidad: 4 llamadas seguidas con vídeo y audio, sin cierres (2026-12-06).
   - [ ] Prueba de sincronía (palmadas) frente a Wadophone. Con RTSP tras
         contestar el vídeo iba ~4 s por detrás del audio SIP: hace falta el paso 3.

Si PJSIP no funciona bien con el Dahua, evaluar el plan B (núcleo de liblinphone).

## Fase 2: app usable (MVP)
- [ ] Servicio en primer plano para recibir llamadas con la app cerrada.
- [ ] Pantalla de llamada entrante a pantalla completa, también con el móvil bloqueado.
- [ ] Integración con Telecom / `ConnectionService`.
- [ ] Configuración de uno o varios porteros (cuenta SIP, extensión, método de apertura).
- [ ] Apertura por HTTP (Dahua) y desde Asterisk, además de DTMF.
- [ ] Historial de llamadas con foto (`snapshot.cgi`): fecha, hora y resultado
      (contestada aquí / en otro teléfono / perdida).
- [ ] Grabación de cada llamada, desde que suena hasta que se cuelga, en un MP4:
      - Mientras suena (y llamadas perdidas): vídeo + audio del portero por RTSP.
      - Tras contestar: vídeo SIP (recodificado con el codificador del móvil) y
        **las dos voces** mezcladas en el puente de audio de PJSIP, como hace
        Wadophone (liblinphone `call.startRecording()`, MKV, solo desde que contesta).
      - Paso intermedio posible: grabar solo desde que se contesta.
      - Carpeta elegida por el usuario (selector de carpetas de Android).
      - Reproducir la grabación al tocar la entrada del historial.
      - Borrado automático pasados N días.
      - Medir: ¿720p o flujo secundario? (RTSP 720p + SIP 720p se atascan por VPN).
      - Depende del servicio en primer plano: solo se graba si la app está en marcha.
- [x] Icono y paleta de colores (design/DoorBellus, aplicados en la app).
- [ ] Diseño visual definitivo de las pantallas.

## Fase 3: publicación en Google Play
- [ ] Ficha de Play, capturas, política de privacidad (incluir grabaciones e historial).
- [ ] Justificación del servicio en primer plano y de los permisos.
- [ ] Instrucciones de acceso para revisores (Google necesitará poder probarla).

## Fase 4: extras
- [ ] Vista en directo de la cámara sin llamada (RTSP), para todos los teléfonos.
- [ ] Vídeo H.265 (RTSP primero; SIP si portero, Asterisk y PJSIP lo permiten).
- [ ] Pasarela de push (FCM) en la red de casa.
- [ ] Notificación "Han llamado" con foto aunque estés fuera de casa.
- [ ] Grabación en casa (pasarela) para no perder visitas con todos los móviles apagados.

## Fase 5: iPhone
- [ ] PushKit + CallKit usando la misma pasarela de push (APNs).
- [ ] Valorar Kotlin Multiplatform para compartir la lógica.
