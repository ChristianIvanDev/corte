import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';

const fallas = new WeakMap();
test.beforeEach(async ({ page, baseURL }) => {
  const lista = [];
  fallas.set(page, lista);
  page.on('pageerror', (e) => lista.push(String(e)));
  page.on('console', (m) => ['error', 'warning'].includes(m.type()) && lista.push(m.text()));
  page.on('request', (r) => new URL(r.url()).origin !== new URL(baseURL).origin && lista.push(`Salió a ${r.url()}`));
});
test.afterEach(({ page }) => expect(fallas.get(page)).toEqual([]));

async function entrar(page) {
  await page.goto('./');
  await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Aceptar y continuar' }).click();
}
const boton = (page) => page.locator('#boton');
const programa = (page, tipo) => page.locator(`.programa[data-tipo="${tipo}"]`);
const cuadros = (page, tipo, v) => programa(page, tipo).locator(`.lista [data-v="${v}"]`);
/** Corre hasta que el programa sin notas lleve estos pagos y corta la luz. */
async function cortarEn(page, pagos) {
  await boton(page).click();
  await page.waitForFunction((n) => document.querySelectorAll('[data-tipo="cero"] .lista [data-v="1"]').length >= n, pagos);
  await boton(page).click();
  await expect(boton(page)).toHaveText('Encender de nuevo');
}

test('pide aceptar las condiciones y lo recuerda', async ({ page }) => {
  await page.goto('./');
  await expect(page.getByRole('dialog')).toBeVisible();
  await page.keyboard.press('Escape');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Aceptar y continuar' })).toBeDisabled();
  await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Aceptar y continuar' }).click();
  await page.reload();
  await expect(boton(page)).toHaveText('Empezar a pagar');
  await expect(page.getByRole('dialog')).toBeHidden();
});

test('sin apagones, los tres cuadran', async ({ page }) => {
  await entrar(page);
  await boton(page).click();
  await expect(boton(page)).toHaveText('Repetir', { timeout: 20_000 });
  await expect(page.locator('#estado')).toContainText('Terminaron bien los tres');
  for (const tipo of ['cero', 'aparte', 'corte']) {
    await expect(cuadros(page, tipo, '1')).toHaveCount(240);
    await expect(programa(page, tipo)).toContainText('Cuadra: cada pago salió una vez.');
  }
});

test('con la luz cortada a medio lote, solo Corte paga una vez', async ({ page }) => {
  await entrar(page);
  await cortarEn(page, 50);
  await expect(page.locator('body')).toHaveClass('apagado');
  // Corte olvidó el lote a medias; los otros ya habían soltado ese dinero.
  const pagados = await cuadros(page, 'cero', '1').count();
  await expect(cuadros(page, 'aparte', '1')).toHaveCount(pagados);
  await expect(cuadros(page, 'corte', '1')).toHaveCount(pagados - (pagados % 20));
  await expect(cuadros(page, 'corte', 's')).toHaveCount(0);
  await page.waitForTimeout(300);
  await expect(cuadros(page, 'cero', '1')).toHaveCount(pagados);

  await boton(page).click();
  await expect(page.locator('body')).not.toHaveClass('apagado');
  await expect(boton(page)).toHaveText('Repetir', { timeout: 25_000 });
  await expect(cuadros(page, 'cero', '2')).toHaveCount(pagados);
  await expect(cuadros(page, 'aparte', '2')).toHaveCount(pagados % 20);
  await expect(cuadros(page, 'corte', '1')).toHaveCount(240);
  await expect(programa(page, 'cero')).toContainText(`Pagó de más ${pagados} pagos.`);
  await expect(programa(page, 'corte')).toContainText('$0');
  await expect(page.locator('#estado')).toContainText(/Sin notas pagó \$[\d,]+ de más.*Corte cuadra\./);

  await page.waitForTimeout(750);
  await boton(page).click();
  await expect(boton(page)).toHaveText('Cortar la luz');
  await expect(cuadros(page, 'cero', '2')).toHaveCount(0);
});

test('un clic justo al terminar no borra el resultado', async ({ page }) => {
  await entrar(page);
  await boton(page).click();
  await page.evaluate(() => new Promise((listo) => {
    const b = document.getElementById('boton');
    new MutationObserver(() => b.textContent === 'Repetir' && (b.click(), listo())).observe(b, { childList: true });
  }));
  await expect(boton(page)).toHaveText('Repetir');
});

test('se maneja con el teclado', async ({ page }) => {
  await entrar(page);
  await boton(page).focus();
  await page.keyboard.press('Enter');
  await expect(boton(page)).toHaveText('Cortar la luz');
  await page.keyboard.press('Space');
  await expect(boton(page)).toHaveText('Encender de nuevo');
  await expect(boton(page)).toBeFocused();
});

for (const colorScheme of ['light', 'dark']) {
  test(`accesible y sin desbordes, ${colorScheme}`, async ({ page }) => {
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' });
    const revisar = async () => expect((await new AxeBuilder({ page }).analyze()).violations.map((v) => `${v.id}: ${v.nodes.map((x) => x.target).join(' ')}`)).toEqual([]);
    await page.goto('./');
    await revisar();
    await page.getByRole('checkbox').check();
    await page.getByRole('button', { name: 'Aceptar y continuar' }).click();
    await cortarEn(page, 25);
    await boton(page).click();
    await expect(cuadros(page, 'cero', '2').first()).toBeAttached();
    await boton(page).click();
    await revisar();
    await boton(page).click();
    await expect(boton(page)).toHaveText('Repetir', { timeout: 25_000 });
    await revisar();
    const { width } = page.viewportSize();
    for (const ancho of [width, 320]) {
      await page.setViewportSize({ width: ancho, height: 700 });
      expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0);
    }
  });
}
