// Capturas del README y la vista previa al compartir. Antes: npm run armar y un servidor en el puerto 4374.
import { chromium } from '@playwright/test';

const n = await chromium.launch({ channel: 'chrome' });
await Promise.all([['claro', 'light', 1280, 900], ['apagado', 'dark', 390, 844], ['og', 'light', 1200, 630]].map(async ([nombre, colorScheme, width, height]) => {
  const c = await n.newContext({ viewport: { width, height }, colorScheme, reducedMotion: 'reduce' });
  await c.addInitScript(() => localStorage.setItem('corte:descargo:v1', 'si'));
  const p = await c.newPage();
  await p.goto('http://127.0.0.1:4374/');
  const boton = p.locator('#boton');
  for (const ms of [2430, 1300]) {
    await boton.click();
    await p.waitForTimeout(ms);
    await boton.click();
  }
  if (nombre !== 'apagado') {
    await boton.click();
    await p.waitForTimeout(2900);
    await boton.click();
    await boton.click();
    await p.waitForTimeout(1500);
  }
  await p.evaluate((og) => { scrollTo(0, og ? 0 : 0); document.activeElement.blur(); }, nombre === 'og');
  await p.screenshot({ path: nombre === 'og' ? 'og.png' : `../docs/${nombre}.png`, fullPage: nombre !== 'og' });
}));
await n.close();
