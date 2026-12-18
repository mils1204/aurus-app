# AURUS Póker — app para Windows y Android

`config.json` dice a las apps a qué servidor entrar. **Para cambiar de dominio solo se edita ese archivo** (nadie reinstala).

- `server`: dirección del póker. `allow`: dominios que la app abre por dentro (los demás van al navegador).
- `apk.version` / `exe.version`: si es mayor que la instalada, la app avisa "Hay versión nueva" y baja la de `url`.

## Windows (`exe/`)
`build.bat` compila `AurusPoker.exe` (no necesita instalar nada). Abre el póker en una ventana propia de Edge/Chrome con su perfil.

## Android (`android/`)
`gradlew.bat assembleRelease` → `app/build/outputs/apk/release/app-release.apk`. Subir `versionCode` en cada versión nueva.
La llave de firma NO está aquí: sin ella no se puede actualizar la APK (guardar copia).
