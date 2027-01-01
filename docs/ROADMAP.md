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
   - [x] Vídeo SIP que se congelaba en el Pixel (#10): PJSIP decodificaba por software
         (`OMX.google.h264.decoder`) y no daba abasto con 720p a 33 fps. PJSIP parcheado
         (#56) para usar el decodificador del móvil (`c2.exynos…` en el Pixel,
         `c2.mtk…` en el OPPO) con su formato de color real, y de reserva el de
         software. Probado en los dos móviles: fluido. El parche corrige además un
         fallo de PJSIP en la búsqueda del decodificador de reserva; todo comunicado
         a PJSIP en pjsip/pjproject#5509.
   - [x] Sin parches: PJSIP de su rama master en un commit fijo (2.18-dev,
         31-12-2026), que ya incluye nuestro decodificador (pjsip/pjproject#5568) y
         el tamaño del búfer de imágenes clave (pjsip/pjproject#5544), además de sus
         arreglos de seguridad. Probado en el OPPO, el Samsung y el Pixel (#186); va
         en la 1.0.5.
   - [ ] Tras perder un paquete de vídeo (datos móviles + VPN) la imagen se para hasta
         la siguiente imagen clave (hasta 2 s). Pedir una imagen clave en cada pérdida
         podría acortarlo (issue aparte, si molesta).

Si PJSIP no funciona bien con el Dahua, evaluar el plan B (núcleo de liblinphone).

## Fase 2: app usable (MVP)
- [x] Servicio en primer plano para recibir llamadas con la app cerrada (#27).
- [x] Pantalla de llamada entrante a pantalla completa, también con el móvil
      bloqueado; con el móvil en uso, notificación con Contestar / Ver / Rechazar.
      El tono sigue al pulsar Ver y los botones de volumen lo silencian (#39, #47).
- [x] Integración con Telecom (core-telecom, autogestionada): llamadas normales a
      la vez, auriculares Bluetooth y relojes.
- [x] Llamadas que se perdían al cambiar entre Wi-Fi y datos móviles: un contacto por
      móvil en Asterisk (`max_contacts=1`, `remove_existing=yes`) (#30, #51).
- [x] Vídeo que se congelaba tras un cambio de red con la llamada en curso (#90).
- [x] Botones de altavoz/auricular y silenciar en la llamada (#91); aviso si falta el
      permiso de micrófono y eventos de vídeo de PJSIP en su hilo (#86).
- [x] Ajustes que se guardan solos, sin botón Guardar (#37); interruptor para
      desconectar la línea SIP (#24); campos ocultos que no se filtran a la
      accesibilidad y se pueden mostrar (#4, #21).
- [x] Abrir la puerta pide confirmación: un toque por error no abre (#32).
- [x] Registros de depuración enviados a un servidor propio en casa (#31).
- [x] Varios porteros (#17): una línea SIP y una lista de porteros, cada uno con su
      nombre, su extensión (para saber cuál llama), su RTSP (Dahua o plantilla
      personalizada) y su código de apertura; el portero actual se migró solo. En
      Inicio, una tarjeta por portero para ver su directo.
- [x] Cámara interior opcional por portero, debajo del vídeo del portero al contestar
      y en el directo, y estado de la puerta (abierta / cerrada) desde un sensor de
      Home Assistant (#57).
- [ ] Vídeo antes de descolgar por portero: RTSP / SIP / ninguno (fase 4, issue aparte).
- [ ] Apertura por HTTP (Dahua) y desde Asterisk, además de DTMF.
- [x] Historial de llamadas con foto (`snapshot.cgi`): fecha, hora y resultado
      (contestada aquí / en otro teléfono / perdida). Página «Llamadas» (#25), que
      se abre desde el botón «Histórico de llamadas» de Inicio.
- [x] Grabación de las llamadas contestadas (#49), como Wadophone (solo desde que
      se contesta): **las dos voces** mezcladas en el puente de audio de PJSIP y,
      si se elige, el vídeo SIP (recodificado con el codificador del móvil), en un
      MP4 (o M4A solo audio). Ajustes (#54): grabar audio sí/no (apagado por
      defecto), grabar vídeo sí/no (activa también el audio), dónde guardar
      (dentro de la app por defecto desde #85, `Descargas/DoorBellus` u otra carpeta
      elegida con el selector de Android), borrado pasados N días y espacio máximo. Se
      reproduce y se comparte desde Llamadas.
  - [x] Grabaciones desincronizadas al compartirlas por apps que recodifican, como
        Signal, y grabaciones que se guardaban solo con audio (#53).
  - [x] Probado en llamadas reales: Descargas y «En la app». El límite
        de espacio (mínimo 500 MB, unos 17 min de vídeo) queda cubierto por los tests
        de `recordingsToDrop`; si salta en uso normal, las llamadas antiguas aparecen
        sin el icono de grabación.
- [x] Llamadas perdidas: aviso con la foto de quién llamó (#176) y su vídeo por RTSP,
      imagen y sonido, grabado por el servicio sin pantalla y guardado solo si nadie
      contesta (#177). Desactivado de serie.
- [ ] Grabar también el trozo de antes de contestar en las llamadas contestadas
      (#175, parte 2): una sola pista de vídeo RTSP y luego SIP, y el audio RTSP hasta
      contestar seguido del WAV de PJSIP.
- [x] Forma de la imagen en porteros que no son 16:9 (#179): ajuste por portero
      «Automática / 16:9 / 4:3»; en automática, la forma de los píxeles o el tamaño del
      flujo principal (DESCRIBE), y 16:9 si no queda claro. Nunca se estira: en las
      grabaciones, bandas negras.
- [x] Icono y paleta de colores (design/DoorBellus, aplicados en la app).
- [x] Textos más claros en Ajustes e Inicio, y sección «Acerca de» con la versión
      instalada (#58).
- [x] Inicio: una tarjeta por portero con una foto de su cámara (cada 5 min mientras
      está en pantalla; en negro si no responde) o una foto propia por privacidad, y
      un LED que respira: verde conectado al SIP, rojo si no (#62).
- [x] Aviso cuando el portero no puede sonar en el móvil: tras 15 min sin servidor SIP
      (ajustable: nunca, 5, 15, 30 o 60), una vez por corte y se quita al reconectar.
      Sin ninguna red, el LED y la notificación del servicio dicen ya que no hay
      registro: antes seguían en verde hasta que caducaba el registro de PJSIP.
- [x] Tarjetas de Inicio: foto cada minuto, la última foto al volver (sin cuadro gris)
      y un LED por cámara, verde si responde a un RTSP DESCRIBE cada 10 s (#68).
- [x] Ajustes: sección «Opciones de la interfaz» con el icono de Contestar y los
      interruptores de los LED de conexión SIP y de cámara (#70).
- [x] Botón «Ver» de la notificación opcional, ayuda del servidor SIP (IP o dominio,
      con puerto) y «Registros de depuración» antes de «Acerca de» (#73).
- [x] Datos del vídeo bajo la imagen (RTSP o SIP, formato, resolución, tiempo de la
      primera imagen), idioma de la app y contacto en «Acerca de» (#75).
- [x] Cámaras Reolink: LED de cámara, vídeo que se paraba esperando el audio y
      cámara interior en blanco (#81).
- [x] Conservar una llamada: no se borra con la limpieza del historial, de las
      grabaciones ni con «Borrar todo» (#83).
- [x] Copia de seguridad de todos los ajustes (contraseñas y fotos propias incluidas)
      en Descargas/DoorBellus, cifrada con una contraseña del usuario (AES-256-GCM,
      PBKDF2), para cambiar de móvil o reinstalar (#63). Rechaza ficheros enormes o
      manipulados (#87).
- [x] El idioma de la app va en la copia de seguridad; con «El del móvil», español si
      el primer idioma del móvil es español y si no inglés (#98).
- [ ] Diseño visual definitivo de las pantallas.

## Fase 3: publicación en Google Play
Paso a paso y lista de pendientes en [PLAY-RELEASE.md](PLAY-RELEASE.md).
- [x] Versión 1.0.1 (versionCode 11), la que se sube a Play: registra cuentas de
      proveedores SIP públicos que usan DNS SRV, como las de los revisores (#131).
- [x] Paquete de Play con todos los idiomas, porque el idioma se elige en Ajustes.
- [x] Política de privacidad (`PRIVACY.md`, #94) y enlace en «Acerca de»; grabaciones
      dentro de la app por defecto y registros remotos que tapan más secretos (#85).
- [x] Ficha de Play y capturas, en inglés y español.
- [x] Justificación del servicio en primer plano y de los permisos.
- [x] Instrucciones de acceso para revisores, con cuentas SIP de un proveedor público.
- [x] Prueba cerrada de 14 días con 12 testers, y acceso a producción concedido.
- [x] **Publicada en Google Play**: versión 1.0.2 (versionCode 12), el 29 de diciembre de
      2026, en todos los países y al 100 %.
- [x] Versión 1.0.3 (versionCode 13): aviso y vídeo de las llamadas perdidas; publicada
      al 100 % el 31 de diciembre de 2026, con su release en GitHub.
- [x] Versión 1.0.4 (versionCode 14): aviso de «sin conexión con el servidor SIP», LED
      en rojo sin red y guía de configuración del Dahua; publicada al 100 % el 1 de
      enero de 2027, con su release en GitHub.
- [x] Versión 1.0.5 (versionCode 15): PJSIP de su rama master sin parches, búfer de
      recepción de 1 MB contra los parones del vídeo, sonido de la grabación tras una
      transferencia cancelada y guía del restream go2rtc; publicada al 100 % el 1 de
      enero de 2027, con su release en GitHub.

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
**Decidido el 30 de diciembre de 2026: seguimos con el servicio** (desde #165 se
recupera solo si se cierra la notificación o Android lo para).
- [ ] Pasarela de push en casa (LXC en Proxmox o la máquina de Asterisk), solo
      conexiones salientes: FCM (Firebase, gratis) para Android.
- [ ] Dialplan: avisar a la pasarela (`CURL()`), esperar a que los móviles se
      registren y marcar o reintentar (Asterisk 22 no trae push integrado).
- [ ] Notificación "Han llamado" con foto aunque estés fuera de casa.
- [ ] Grabación en casa (pasarela) para no perder visitas con todos los móviles apagados.
- Fuera de casa hace falta WireGuard siempre activo (el usuario ya lo tiene).
- Enviar a FCM exige la clave privada del proyecto Firebase, que no se puede repartir
  a las pasarelas de otros usuarios: con ella cualquiera mandaría push a todos. Para
  usuarios de Play haría falta un **relay central nuestro** con la clave, expuesto a
  internet y por tanto a abuso y saturación (aviso de jguillen-lab). Defensas:
  - Un secreto aleatorio por instalación, que la app registra en el relay junto a su
    token FCM; el dialplan lo envía y el relay nunca deja elegir el móvil destino.
  - Límite por secreto (p. ej. 1 push cada 10 s y unos cientos al día): un secreto
    robado solo molesta a un móvil.
  - Push vacío ("despierta"), sin nombres, IP ni extensiones.
  - Sin secreto válido se rechaza enseguida, con Cloudflare delante.
  - El servicio actual sigue como opción para quien no quiera Google ni internet.
- Coste además: Firebase (librería cerrada; sin Google Play Services no hay push, y
  F-Droid pediría una variante sin ella), mantener el relay (un timbre que no suena
  es grave), declaración de datos de Play y política de privacidad (token del móvil).
- UnifiedPush con ntfy propio no evita el servicio: con servidor propio, la app ntfy
  mantiene su propio servicio en primer plano. En Android, sin servicio propio solo
  hay FCM.

## Fase 6: iPhone
iOS no permite un servicio en segundo plano: las llamadas despiertan la app por push.
- [ ] **Lo primero, antes de programar nada:** pedir a Apple el permiso de Local Push
      Connectivity (`com.apple.developer.networking.networkextension`, valor
      `app-push-provider`), aunque sea solo para desarrollo. Según la respuesta se
      elige el camino.
- [ ] Apple Developer Program, compilación en Mac (o Mac en la nube) y TestFlight.
- [ ] Camino A, **Local Push Connectivity** (iOS 14+): una extensión de la app mantiene
      una conexión con un servidor de la LAN mientras el iPhone está en la Wi-Fi de casa
      (por SSID), sin APNs ni relay, y avisa a CallKit. Es lo más parecido al servicio
      de Android. Solo funciona en esa Wi-Fi. Falta ver qué habla con la extensión:
      un servidor pequeño que vigile Asterisk o SIP en la propia extensión.
- [ ] Camino B, **PushKit + CallKit** con APNs: cada push VoIP debe mostrar una
      llamada en CallKit (iOS 13+) o iOS mata la app. La clave de APNs, como la de
      FCM, solo puede vivir en un relay nuestro, con las defensas de la Fase 5 (FCM no
      sirve para push VoIP).
- [ ] Límite de iOS: la llamada entrante usa la pantalla del sistema (CallKit), sin
      vídeo antes de contestar en la pantalla de bloqueo.
- [ ] Valorar Kotlin Multiplatform para compartir la lógica (PJSIP compila para iOS).
- El permiso de Local Push no está garantizado: en los foros de Apple hay quien lo
  obtiene en unas 4 semanas, quien espera meses sin respuesta, quien recibe rechazos y
  quien lo obtiene solo para desarrollo (para la App Store hay que volver a pedirlo).
  Apple lo pensó para redes sin internet (barcos, hospitales, fábricas) y podría
  contestar "usad PushKit". Argumentos para la solicitud:
  1. Es un intercomunicador de la propia casa: el portero y la centralita están en
     la misma red local que el teléfono.
  2. Privacidad: ningún dato de las llamadas sale de la casa, no hay servidores de
     terceros.
  3. Un timbre tiene que sonar aunque se caiga internet, y con APNs no sonaría.
  Fuentes: [documentación](https://developer.apple.com/documentation/networkextension/local-push-connectivity),
  hilos de los foros [819261](https://developer.apple.com/forums/thread/819261),
  [834979](https://developer.apple.com/forums/thread/834979) y
  [858644](https://developer.apple.com/forums/thread/858644).
