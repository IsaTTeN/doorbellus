# Arquitectura y decisiones técnicas

Decisiones tomadas al planificar el proyecto (diciembre 2026). Cada una indica
el porqué, para poder revisarla con criterio si cambian las circunstancias.

## Contexto

- El usuario tiene un **portero Dahua (serie VTO)** registrado en un
  **Asterisk propio**, que **no es accesible desde internet**.
- Viene de **Wadophone**, un fork de Linphone. Problemas que motivan este
  proyecto: interfaz recargada con funciones que no usa, dependencia de las
  alphas de liblinphone (rompen la compilación entre builds) y el vídeo del
  portero **no se ve antes de descolgar** (early media desactivado por defecto).

## Pila tecnológica

| Pieza | Decisión | Por qué |
|---|---|---|
| Lenguaje Android | Kotlin | Estándar actual de Android. |
| Interfaz | Jetpack Compose + Material 3 | UI moderna y declarativa, sin la herencia de layouts XML de Linphone. |
| Motor SIP / audio / vídeo | **PJSIP (pjsua2)** | Maduro, muy usado en porteros e intercomunicadores; H.264/VP8, SRTP, ICE, DTMF, cancelación de eco. Funciona también en iOS. |
| Alternativa al motor | liblinphone (solo el núcleo) | Ya probado con el Dahua, pero ata a sus alphas y cambios de API. Plan B si PJSIP da problemas con el portero. |
| Licencia | GPL-3.0 | PJSIP es GPL (o licencia comercial); compatible. |

**No se escribe desde cero** la pila SIP/RTP: la parte difícil (eco, jitter,
cambios de red, cifrado) ya está resuelta en el motor. El valor de DoorBellus
está en la app.

El motor queda detrás de una **interfaz propia** (p. ej. `SipEngine`), para
poder cambiar PJSIP por otro sin tocar la UI.

## Funciones clave

### Vídeo antes de descolgar
Es el requisito número 1. **Medido con el portero real (ver
[DOORBELL-DAHUA.md](DOORBELL-DAHUA.md)): el Dahua no envía vídeo por SIP hasta que
se descuelga**, aunque reciba un 183 con SDP. Por tanto el early media SIP no
sirve para este portero, con ningún cliente.

Decisión (diciembre 2026, sustituye a la de early media SIP): **modo híbrido**.
- **Mientras suena:** la app abre el **stream RTSP del portero** (substream, arranca
  rápido) y lo pinta en la pantalla de llamada. Reserva: `snapshot.cgi`.
- **Al descolgar:** audio **y vídeo** por SIP a través de Asterisk, como Wadophone
  (mismo camino que ya funciona, sin desfase apreciable). La última imagen RTSP se
  mantiene hasta que se pinta la primera del vídeo SIP; entonces se cierra el RTSP.
  Nada más contestar se pide una imagen completa (RTCP PLI/FIR o INFO
  `picture_fast_update`).
- **Contestado en otro teléfono** (`CANCEL` con "Call completed elsewhere"): la app
  cierra al instante el RTSP y la pantalla de llamada. Quien no contestó no ve la
  conversación.
- La app **nunca** envía audio del micrófono antes de descolgar.
- La vista en directo sin llamada (RTSP) está disponible en todos los teléfonos.
- En el código, el vídeo va detrás de una "fuente de vídeo" intercambiable
  (RTSP / SIP), igual que el motor detrás de `SipEngine`.
- Comprobado que el portero sirve RTSP y una llamada SIP con vídeo a la vez.

### Códecs de vídeo
- **H.264** ahora (lo que envía el portero por SIP; perfil Baseline).
- **H.265**: futuro. Por RTSP sale casi gratis (Media3 lo soporta si el móvil lo
  decodifica), así que la vista RTSP no fija el códec. Por SIP depende de que el
  portero lo ofrezca por SIP (hoy solo ofrece H.264), de Asterisk y de PJSIP;
  se evalúa cuando todo funcione con H.264.

### Apertura de puerta: tres métodos intercambiables
Configurable por portero, detrás de una interfaz común (p. ej. `DoorOpener`):
1. **DTMF** dentro de la llamada (lo que usa hoy el usuario).
2. **HTTP** al portero: en Dahua, `/cgi-bin/accessControl.cgi?action=openDoor&channel=1...`
   con autenticación digest.
3. **Desde Asterisk**: la app pide al PBX que active la apertura (dialplan / AMI / ARI).

### Integración con el Dahua (API HTTP)
A verificar con el modelo y firmware reales:
- `snapshot.cgi`: foto al instante (historial, imagen de la notificación).
- **RTSP** (`/cam/realmonitor?channel=1&subtype=0`): vista en directo sin llamada.
- `eventManager.cgi`: eventos como "botón pulsado".

## Recibir llamadas con la app cerrada

### Fase 1: servicio en primer plano (Android)
- Registro SIP permanente con un *foreground service*, como Wadophone.
- Todo local, sin infraestructura extra.
- Contras: batería, fabricantes que matan apps en segundo plano y escrutinio de
  Google Play sobre servicios `specialUse`.

Implementado (diciembre 2026, paquete `background`):
- `CallService`: tipo `specialUse` mientras espera, como el servicio *keep alive*
  de Linphone 6 para cuentas sin push. Mientras suena o dura una llamada se añade
  `phoneCall`, y al contestar también `microphone`, para que el otro lado nos siga
  oyendo si se sale de la pantalla de llamada. No espera como `phoneCall` porque
  Android 15+ no deja arrancar servicios `phoneCall` ni `microphone` desde
  `BOOT_COMPLETED`, y Play solo los acepta durante una llamada real.
- El motor sigue siendo de `DoorBellusApp` (registra al cambiar los ajustes); el
  servicio solo mantiene vivo el proceso, enseña las llamadas y renueva el registro.
- Arranca desde la app, al encender el móvil y tras actualizar la app, solo si hay
  cuenta SIP; se para al borrarla.
- Llamada entrante: notificación `CallStyle` (Contestar / Rechazar) con
  `fullScreenIntent` a `CallActivity`, la **única** pantalla que se ve sobre la de
  bloqueo (los ajustes tienen contraseñas). Contestada, la notificación del servicio
  pasa a ser la de llamada en curso (`CallStyle` con Colgar, canal propio sin sonido).
  El "Contestar" de la notificación se ejecuta al mostrarse la pantalla de llamada
  (`onResume`), no antes: así la app puede usar el micrófono aunque arrancara en segundo
  plano.
- **Una sola interfaz por llamada** (`Ringing` en `BackgroundRules.kt`):
  - Ninguna pantalla de la app delante: notificación de llamada que suena (emergente
    con el móvil desbloqueado, pantalla completa con el móvil bloqueado).
  - Una pantalla de la app delante y móvil desbloqueado (la app ya estaba abierta, o se
    pulsó "Ver"): la pantalla de llamada, y debajo la misma notificación pasada al canal
    `calls_on_screen` (mismo tono, sin ventana emergente que la tape). Se actualiza, no se
    sustituye: el tono insistente sigue sin reiniciarse (#39).
  - Bloqueado, con la pantalla de llamada encima: sigue sonando la notificación.
  - Siempre suena la notificación, nunca la app: mientras suena una llamada de Telecom,
    Android se queda los botones de volumen y solo silencia sonidos de notificación; un
    tono propio de la app (el antiguo `AppRinger`) no se podía callar con ellos (#47).
  - Al salir de la pantalla de llamada mientras suena, vuelve la ventana emergente.
- **Experimento, retirado: "Siempre a pantalla completa".** Con el móvil desbloqueado
  y otra app delante, Android convierte la pantalla completa en notificación emergente,
  por diseño. Se probó (diciembre 2026, Pixel con Android 17) que el servicio abra
  `CallActivity` directamente con el permiso especial `SYSTEM_ALERT_WINDOW` ("Mostrar
  sobre otras apps"), que exime del bloqueo de abrir pantallas en segundo plano: abría
  la pantalla de llamada en unos 50 ms, una vez por llamada, con la notificación de
  respaldo si no se abría en 1,5 s. Se retiró porque Play solo acepta ese permiso para
  funciones críticas sin alternativa, y "Ver" ya abre la pantalla con un toque.
  Alternativa sin permiso nuevo, sin probar: registrar la llamada en Telecom por la vía
  antigua (`ConnectionService`, forzando `backwardsCompatSdkLevel` en `core-telecom`),
  porque mientras Telecom está vinculado al servicio la app puede abrir pantallas; la
  vía nueva de `core-telecom` (`addCall`, Android 14+) no lo permite. Depende de un
  detalle interno de Android, no de una API documentada.
- **El timbre es el sonido del canal de llamadas** (tono del móvil, repetido con
  `FLAG_INSISTENT`), no lo reproduce la app: desde Android 17 el audio de un servicio
  sin permiso "mientras se usa" (p. ej. arrancado al encender el móvil) se silencia.
- Cada llamada lleva un **identificador propio** (`CallState.id`): notificaciones,
  pantalla y Telecom actúan solo sobre su llamada; un Contestar viejo nunca coge la
  siguiente. Un segundo INVITE mientras hay llamada se rechaza (486) sin tocar la primera.
- **Android 17 (target 37) bloquea la red local** sin el permiso en tiempo de ejecución
  `ACCESS_LOCAL_NETWORK` (grupo "dispositivos cercanos"), también para entrar: sin él
  no llegan ni el REGISTER ni el INVITE. Se pide al abrir la app y el inicio lo avisa.
- El motor bloquea el sueño del procesador (wake lock) **en cuanto llega el INVITE** y
  hasta que acaba la llamada, como hace liblinphone durante sus transacciones SIP: el
  móvil puede haber despertado solo por ese paquete. También bloquea el ahorro de
  energía del Wi-Fi durante la llamada (en Android 14+ solo actúa con la pantalla
  encendida, que es el caso de la pantalla de llamada).
- Con el móvil dormido (Doze) el temporizador de PJSIP no corre: una alarma
  *while-idle* renueva el REGISTER cada 10 min y el registro dura 30 min. Linphone no
  lo hace (registro de 1 h y renueva cuando el móvil despierta por otro motivo, p. ej.
  los OPTIONS de Asterisk); aquí se prefiere no depender de eso.
- La pantalla de inicio pide lo que falte: notificaciones, pantalla completa y
  quitar la optimización de batería.
- La notificación del servicio no se puede hacer fija: desde Android 14 el usuario puede
  deslizar la de cualquier *foreground service*, aunque sea `ongoing` (solo se libran las
  `CallStyle`, las apps de empresa y la pantalla bloqueada). Deslizarla solo la oculta: el
  servicio y el registro siguen (comprobado en un OPPO con Android 17). Por eso su
  `deleteIntent` pide al servicio que la publique otra vez al momento (#164). Quien no la
  quiera ver puede silenciar su canal en los ajustes de Android.
- Si el sistema mata el proceso, `START_STICKY` arranca el servicio de nuevo (unos 3 s en
  el OPPO). «Detener» en el panel de apps activas cierra la app sin volver a arrancarla,
  pero conserva sus alarmas (`am stop-app`): la siguiente alarma de renovación encuentra
  el proceso sin servicio y lo vuelve a arrancar. Android lo permite desde segundo plano
  si la app está fuera de la optimización de batería; si lo rechaza (en
  `startForegroundService` o luego en `startForeground`), avisa con «DoorBellus ha dejado
  de escuchar», que abre la app al tocarlo. Así también vuelve tras un «Detener» hecho a
  propósito: para un portero lo normal es querer que escuche siempre, y quien no quiera
  borra la cuenta SIP. «Forzar detención» borra también las alarmas: nada puede avisar
  hasta que se abra la app.
- Al arrancar, el log dice por qué terminó el proceso anterior
  (`getHistoricalProcessExitReasons`, Android 11+): el sistema, el usuario, un fallo…
  Para saber qué pasó cuando un móvil deja de escuchar.
- `TelecomCalls`: cada llamada se registra en Telecom (autogestionada, con
  `core-telecom`), como Linphone con su `ConnectionService`. Android sabe que hay una
  llamada: auriculares Bluetooth y relojes pueden contestar o colgar, y si se contesta
  una llamada de teléfono, la del portero se cuelga (no admite espera). El motor sigue
  siendo la única fuente de verdad; sin Telecom, la llamada funciona igual.
  Pendiente de probar: que Telecom y `AudioRoute` no se pisen (modo de audio, altavoz
  frente a auriculares Bluetooth); si chocan, con Telecom el audio se pide con
  `requestEndpointChange()` y Telecom manda en el modo.
- Pendiente para Play (Fase 3): un interruptor para dejar de escuchar en segundo plano
  sin borrar la cuenta.
- Encaje del push (Fase 5): la presentación (notificación, pantalla, Telecom) se
  reutiliza tal cual. Hará falta una **política de registro** explícita: "siempre
  registrado" (hoy) o "registrarse al recibir el push" (sin alarma de renovación). El
  `FirebaseMessagingService` arrancaría `CallService` en este segundo modo, y la pasarela
  de casa reintentaría el INVITE mientras el móvil despierta y se registra.

### Fase 2: pasarela de push
- Pieza pequeña en la red de casa: Asterisk la avisa cuando llama el portero y
  ella envía el push (FCM en Android, APNs/PushKit en iOS). Solo hace
  **conexiones salientes**: no hay que abrir puertos.
- La app despierta, se registra en el Asterisk local (o vía VPN) y atiende.
- Fuera de casa sin VPN: llega igualmente "Han llamado al timbre" con la foto.
- **Es requisito para iPhone**: iOS no permite sockets SIP en segundo plano;
  la única vía es PushKit + CallKit.

La app se diseña desde el principio para que el push se añada sin rehacerla.

## Acceso desde fuera de casa
El Asterisk no está en internet: para **contestar** fuera de casa hace falta
VPN (p. ej. WireGuard). No se plantea exponer el Asterisk.

## Android: integración con el sistema
- `ConnectionService` / Telecom (o `core-telecom`) para la pantalla de llamada
  nativa, la pantalla de bloqueo y los dispositivos de audio.
- Notificación a pantalla completa para la llamada entrante (permiso
  `USE_FULL_SCREEN_INTENT`, permitido para apps de llamadas).
- Marcar como **opcionales** las funciones de hardware deducidas de permisos
  (WiFi, Bluetooth) para no excluir dispositivos en Play (lección de Wadophone).

## iPhone (futuro)
- PushKit (push VoIP) + CallKit; cada push VoIP debe mostrar una llamada en CallKit.
- PJSIP compila para iOS. Lógica compartida posible con Kotlin Multiplatform
  (porteros, apertura, historial).
- Requiere cuenta Apple Developer y un Mac o CI en la nube para compilar.

## Lecciones aprendidas de Wadophone
- **Fijar versiones exactas** de dependencias nativas (nada de `5.6.+`).
- El icono de notificación debe ser una silueta monocroma sobre transparente.
- La clave de firma y su `keystore.properties` nunca van al repositorio; copia
  de seguridad fuera del PC.
- Si se declara Android Auto, Google exige **dos cuentas de prueba** que
  funcionen: no declararlo salvo que de verdad se use.
- Justificar los permisos sensibles (contactos, servicio en primer plano) en
  Play Console desde el principio.
