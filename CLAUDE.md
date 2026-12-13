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
  Con el móvil conectado por USB, Claude puede instalar y leer logs con
  `~/Android/Sdk/platform-tools/adb` (no está en el PATH).
- Equipo: el dueño (IsaTTeN, en Finlandia, prueba por VPN) y su hermano (mismo
  portero, prueba en su LAN). Cada uno con su Asterisk y sus credenciales, que
  nunca van al repo.
- En el PC del dueño Claude no puede hacer `git push` (sin credenciales de
  GitHub): commits locales y el usuario hace el push. En otros PCs, preguntar.

## Flujo de trabajo en equipo (ver CONTRIBUTING.md)
- `main` está protegida: **nunca commits directos a `main`**. Antes de empezar una
  tarea, `git switch main && git pull` y crear una rama (`git switch -c <tarea>`).
  Si al empezar estás en `main` con cambios, muévelos a una rama nueva.
- Una rama por tarea, corta; se fusiona por pull request. GitHub Actions compila
  cada PR y deja el APK de depuración como artefacto.
- **Todo lo del repositorio en inglés** (issues, PR, commits, ramas, comentarios,
  docs nuevas), aunque con el usuario se hable en español.
- **Conventional Commits** en commits y títulos de PR (`feat(call): ...`,
  `fix(sip): ...`, `docs: ...`); tipos y ámbitos en CONTRIBUTING.md. Ramas
  `<tipo>/<descripcion>`. La PR lleva `Closes #N`; se fusiona con *Squash and
  merge*, así que el título de la PR es el mensaje final en `main`.
- Antes de cada commit: `./gradlew ktlintFormat` y luego
  `./gradlew ktlintCheck testDebugUnitTest assembleDebug` (estilo en `.editorconfig`;
  convenciones de código en la sección «Code conventions» de CONTRIBUTING.md). Lógica nueva
  que se pueda probar sin móvil, con su test en `app/src/test`.
- Para abrir la app por adb: `adb shell am start -n
  io.github.isatten.doorbellus.debug/io.github.isatten.doorbellus.MainActivity`.
  Nunca `monkey` (manda una pulsación al azar: activó Accesibilidad con
  interruptores en el móvil del usuario).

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
  `local.properties`, credenciales, IP y extensiones de porteros y Asterisk.
  Única excepción: `app/debug.keystore`, clave de depuración compartida a
  propósito (no es secreta, solo firma versiones de prueba).
- No usar marcas de terceros (Dahua, etc.) en el nombre, icono o ficha de Play.

## Entorno de compilación (este PC, Linux)
- Android SDK en `~/Android/Sdk` (instalado para Wadophone). compileSdk 37.1.
- JDK 17 del sistema. Gradle 9.6.0 (wrapper), AGP 9.5.3 con Kotlin integrado, Kotlin 2.4.0.
- `applicationId` = `io.github.isatten.doorbellus` (permanente). Debug añade `.debug`.
- Firma de release: clave de subida en `~/keystores/doorbellus/doorbellus-upload.jks`
  (alias `doorbellus-upload`), leída desde `keystore.properties` en la raíz (no se
  sube). Sin ese fichero la release sale sin firmar.
- Compilar: `./gradlew assembleDebug` / `./gradlew assembleRelease`.
