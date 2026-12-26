// Arma sitio/: la página y sus dos tipografías.
import { cpSync, mkdirSync, rmSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const ruta = (r) => fileURLToPath(new URL(r, import.meta.url));
rmSync(ruta('sitio'), { recursive: true, force: true });
mkdirSync(ruta('sitio'));
for (const f of ['index.html', 'app.js', 'simulacion.js', 'estilo.css', 'favicon.svg', 'og.png']) cpSync(ruta(f), ruta(`sitio/${f}`));
for (const f of ['besley', 'instrument-sans']) {
  cpSync(ruta(`node_modules/@fontsource-variable/${f}/files/${f}-latin-wght-normal.woff2`), ruta(`sitio/${f}.woff2`));
  cpSync(ruta(`node_modules/@fontsource-variable/${f}/LICENSE`), ruta(`sitio/${f}-LICENCIA.txt`));
}
