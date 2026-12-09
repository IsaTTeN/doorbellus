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
  - [x] Probar RTSP y `snapshot.cgi` del portero: RTSP mientras suena y en directo;
        la foto (Digest) se pide al sonar y va al historial (#25).
- [x] Nueva clave de firma solo para DoorBellus (no reutilizar la de Wadophone).
  - [ ] Copia de seguridad **fuera del PC** de `~/keystores/doorbellus/`.

## Fase 1: prototipo técnico (spike)
Objetivo: demostrar que el motor funciona con el Dahua antes de diseñar la UI.
- [x] Proyecto Android base (Kotlin, Compose, Gradle con versiones fijadas).
- [x] Tests unitarios (JVM) de ajustes y lógica SIP, ejecutados en cada PR (#11).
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
   - [x] "Contestado en otro teléfono": cerrar vídeo y pantalla al recibir CANCEL
         (y queda así en el historial).
3. Vídeo SIP tras descolgar
   - [x] Vídeo H.264 de Asterisk tras contestar (solo recepción, cámara del móvil nunca
         abierta), con relevo RTSP → SIP al dibujarse la primera imagen. Probado por VPN:
         fluido, 720p. Tras NAT hay que enviar vídeo de relleno (barras de color).
   - [x] Relevo rápido: ~2 s de contestar a imagen SIP (4 s si toca esperar la imagen
         clave; GOP del portero = 50 a 25 fps). Barras de relleno a 10 fps para que
         Asterisk aprenda la dirección enseguida.
   - [x] Estabilidad: 4 llamadas seguidas con vídeo y audio, sin cierres (2026-12-06).
   - [x] Imágenes clave cortadas (vídeo congelado o a tirones, sobre todo en el Pixel):
         PJSIP parcheado para recibir imágenes de hasta 512 paquetes (antes 100;
         #15 no bastaba con el portero real, ver #10).
   - [x] Confirmarlo con el portero real y movimiento delante, en los dos móviles:
         ya no sale "array is full" en el log.
   - [x] Prueba de sincronía (palmadas) frente a Wadophone (#1): con el vídeo SIP
         tras contestar, labios y voz van a la par.
   - [ ] Vídeo SIP que se congela en el Pixel (#10): PJSIP decodifica por software
         (`OMX.google.h264.decoder`) y no da abasto. Primero, bajar imágenes por
         segundo y bitrate en el portero; después, parchear PJSIP para usar el
         decodificador por hardware (`c2.*`) con su formato de color real.

Si PJSIP no funciona bien con el Dahua, evaluar el plan B (núcleo de liblinphone).

## Fase 2: app usable (MVP)
- [x] Servicio en primer plano para recibir llamadas con la app cerrada (#27).
- [x] Pantalla de llamada entrante a pantalla completa, también con el móvil
      bloqueado; con el móvil en uso, notificación con Contestar / Ver / Rechazar.
      El tono sigue al pulsar Ver y los botones de volumen lo silencian (#39, #47).
- [x] Integración con Telecom (core-telecom, autogestionada): llamadas normales a
      la vez, auriculares Bluetooth y relojes.
- [ ] Llamadas que se pierden al cambiar entre Wi-Fi y datos móviles (#30).
- [x] Ajustes que se guardan solos, sin botón Guardar (#37); interruptor para
      desconectar la línea SIP (#24); campos ocultos que no se filtran a la
      accesibilidad y se pueden mostrar (#4, #21).
- [x] Abrir la puerta pide confirmación: un toque por error no abre (#32).
- [x] Registros de depuración enviados a un servidor propio en casa (#31).
- [x] Varios porteros (#17): una línea SIP y una lista de porteros, cada uno con su
      nombre, su extensión (para saber cuál llama), su RTSP (Dahua o plantilla
      personalizada) y su código de apertura; el portero actual se migró solo. En
      Inicio, una tarjeta por portero para ver su directo.
- [ ] Vídeo antes de descolgar por portero: RTSP / SIP / ninguno (fase 4, issue aparte).
- [ ] Apertura por HTTP (Dahua) y desde Asterisk, además de DTMF.
- [ ] Historial de llamadas con foto (`snapshot.cgi`): fecha, hora y resultado
      (contestada aquí / en otro teléfono / perdida). Página «Calls» (#25).
- [ ] Grabación de cada llamada (#25), desde que suena hasta que se cuelga, en un MP4:
      - Mientras suena (y llamadas perdidas): vídeo + audio del portero por RTSP.
      - Tras contestar: vídeo SIP (recodificado con el codificador del móvil) y
        **las dos voces** mezcladas en el puente de audio de PJSIP, como hace
        Wadophone (liblinphone `call.startRecording()`, MKV, solo desde que contesta).
      - Paso intermedio posible: grabar solo desde que se contesta.
      - Ajustes: grabar sí/no (apagado por defecto), carpeta elegida por el
        usuario (selector de carpetas de Android), calidad, qué grabar (toda la
        llamada o solo las contestadas) y espacio máximo.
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
- [x] Vista en directo de la cámara sin llamada (RTSP), para todos los teléfonos.
- [ ] Vídeo H.265 (RTSP primero; SIP si portero, Asterisk y PJSIP lo permiten).
- [ ] Opción avanzada por portero, "Vídeo antes de contestar: RTSP / SIP / ninguno".
      En modo SIP se responde 183 con SDP (audio solo recibir, el micrófono nunca
      sale antes de contestar) y no hay relevo al contestar. El portero del usuario
      no envía vídeo antes del 200 OK, y `Dial()` a varios destinos no reenvía
      medios del llamante: probar solo con un portero que lo soporte (RTSP por defecto).

## Fase 5: push (opcional, de lo último)
Alternativa o complemento al servicio en primer plano. Duda del usuario: el aviso
tarda más (push, despertar, registro y marcación), así que medir antes de decidir.
- [ ] Pasarela de push en casa (LXC en Proxmox o la máquina de Asterisk), solo
      conexiones salientes: FCM (Firebase, gratis) para Android.
- [ ] Dialplan: avisar a la pasarela (`CURL()`), esperar a que los móviles se
      registren y marcar o reintentar (Asterisk 22 no trae push integrado).
- [ ] Notificación "Han llamado" con foto aunque estés fuera de casa.
- [ ] Grabación en casa (pasarela) para no perder visitas con todos los móviles apagados.
- Fuera de casa hace falta WireGuard siempre activo (el usuario ya lo tiene).

## Fase 6: iPhone
- [ ] Apple Developer Program, compilación en Mac (o Mac en la nube) y TestFlight.
- [ ] PushKit + CallKit con la misma pasarela, enviando directo a APNs (FCM no
      sirve para push VoIP).
- [ ] Límite de iOS: la llamada entrante usa la pantalla del sistema (CallKit), sin
      vídeo antes de contestar en la pantalla de bloqueo.
- [ ] Valorar Kotlin Multiplatform para compartir la lógica.
