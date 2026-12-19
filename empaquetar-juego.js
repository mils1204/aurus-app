'use strict';
/* 📦 Copia el juego (AURUS-POKER/public: póker + 3 archivos sueltos) dentro de la APK: android/app/src/main/assets/www
   + files.json con la huella de cada archivo (la misma que da /api/app-files). Solo archivos guardados en git.
   Uso: node empaquetar-juego.js   (antes de compilar la APK) */
const fs = require('fs');
const path = require('path');
const { execSync } = require('child_process');

const POKER = path.resolve(__dirname, '..', 'AURUS-POKER');
const OUT = path.join(__dirname, 'android', 'app', 'src', 'main', 'assets', 'www');
const { listAppFiles } = require(path.join(POKER, 'app-files.js'));

const tracked = new Set(execSync('git ls-files public', { cwd: POKER, encoding: 'utf8' })
  .split('\n').filter(Boolean).map(f => f.replace(/^public/, '')));
const files = listAppFiles(path.join(POKER, 'public'), tracked);

fs.rmSync(OUT, { recursive: true, force: true });
let bytes = 0;
for (const rel of Object.keys(files)) {
  const dst = path.join(OUT, rel);
  fs.mkdirSync(path.dirname(dst), { recursive: true });
  fs.copyFileSync(path.join(POKER, 'public', rel), dst);
  bytes += files[rel][1];
}
fs.writeFileSync(path.join(OUT, 'files.json'), JSON.stringify({ v: 1, files }));
console.log(`Juego empaquetado: ${Object.keys(files).length} archivos, ${(bytes / 1048576).toFixed(1)} MB → ${OUT}`);
