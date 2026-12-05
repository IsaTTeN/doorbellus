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

### Vídeo antes de descolgar (early media)
Es el requisito número 1. Al recibir la llamada del portero, la app acepta
early media (respuesta 183 con SDP) y pinta el vídeo entrante en la pantalla de
llamada. Para no revelar presencia a cualquiera que llame, se acepta early media
**solo para los porteros configurados**.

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
