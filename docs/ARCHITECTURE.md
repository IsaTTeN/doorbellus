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
  bloqueo (los ajustes tienen contraseñas).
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
- `TelecomCalls`: cada llamada se registra en Telecom (autogestionada, con
  `core-telecom`), como Linphone con su `ConnectionService`. Android sabe que hay una
  llamada: auriculares Bluetooth y relojes pueden contestar o colgar, y si se contesta
  una llamada de teléfono, la del portero se cuelga (no admite espera). El motor sigue
  siendo la única fuente de verdad; sin Telecom, la llamada funciona igual.
- Encaje del push (Fase 5): el `FirebaseMessagingService` solo tendría que arrancar
  `CallService` al recibir el aviso (un push de prioridad alta permite arrancar un
  servicio en primer plano); el registro, la notificación y la pantalla son los mismos.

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
