# Cómo trabajamos en DoorBellus

Somos dos personas con el mismo portero. Estas reglas evitan que nos pisemos y que
`main` se rompa.

## Primera vez

1. Acepta la invitación de GitHub al repositorio (llega por correo).
2. Clona el repositorio: en GitHub Desktop, *File → Clone repository* y elige
   `IsaTTeN/doorbellus`.
3. Para compilar necesitas JDK 17 y el SDK de Android (lo más fácil: instalar
   Android Studio). Después:
   ```bash
   ./gradlew assembleDebug
   ```
   El APK queda en `app/build/outputs/apk/debug/app-debug.apk`. No hace falta el
   NDK: PJSIP ya va compilado en el repositorio.
4. En tu Asterisk, crea una extensión para DoorBellus con `allow=ulaw`,
   `allow=h264` y `direct_media=no` (ver README).

## Cada tarea

1. **Parte de lo último:** cambia a `main` y trae los cambios (*Fetch origin* →
   *Pull origin* en GitHub Desktop).
2. **Crea una rama** para la tarea (*Current branch → New branch*), con un nombre
   claro: `servicio-primer-plano`, `fix-audio-bluetooth`…
3. Trabaja y haz commits en esa rama.
4. **Súbela** (*Publish branch*) y abre una **pull request** hacia `main`
   (*Create Pull Request*). Explica qué cambia y cómo lo has probado.
5. GitHub la compila solo. Si sale una ✗ roja, no compila: arréglalo antes.
6. El otro la revisa y la prueba. El APK está en la PR: *Checks → Build →
   Artifacts*.
7. Se fusiona en GitHub (*Squash and merge*) y se borra la rama.

Consejos:
- Ramas **cortas** (pocos días). Cuanto más vive una rama, más conflictos.
- Antes de empezar algo, mira o crea un **Issue** y asígnatelo, para no hacer los
  dos lo mismo.
- Si GitHub dice que tu rama está desactualizada, actualízala desde `main`
  (*Branch → Update from main* en GitHub Desktop).

## Lo que nunca se sube

- Contraseñas, IP, extensiones o números de serie de tu casa: van en los Ajustes
  de la app en tu móvil, no en el código.
- La clave de firma de Google Play (`keystore.properties`, `*.jks`): solo la
  tiene el dueño del proyecto.
- `app/debug.keystore` **sí** está en el repositorio a propósito: es la clave de
  pruebas compartida, para que un APK de prueba de cualquiera de los dos se
  instale encima de otro sin desinstalar. No sirve para Google Play.

## Pruebas y registros

Para ver qué pasa en el móvil durante una llamada (depuración USB activada):
```bash
adb logcat -s DoorBellus PJSIP
```
Lo aprendido sobre el portero (tiempos, fallos y sus causas) va en
[docs/DOORBELL-DAHUA.md](docs/DOORBELL-DAHUA.md), para que lo tengamos los dos.
