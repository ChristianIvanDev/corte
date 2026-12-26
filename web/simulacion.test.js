import assert from 'node:assert/strict';
import { test } from 'node:test';
import { LOTE, montos, PAGOS, Programa } from './simulacion.js';

const correr = (tipo, cortes) => {
  const p = new Programa(tipo);
  for (const pasos of cortes) {
    for (let i = 0; i < pasos; i++) p.paso();
    p.apagon();
  }
  while (!p.listo) p.paso();
  return p;
};

test('sin apagones, los tres pagan una sola vez', () => {
  for (const tipo of ['cero', 'aparte', 'corte']) assert.deepEqual(correr(tipo, []).veces, new Array(PAGOS).fill(1));
});

test('un apagón en cada momento posible', () => {
  for (let n = 1; n < PAGOS; n++) {
    assert.equal(correr('cero', [n]).repetidos, n);
    assert.equal(correr('aparte', [n]).repetidos, n % LOTE);
    assert.equal(correr('aparte', [n]).pagados, PAGOS);
    const p = correr('corte', [n]);
    assert.deepEqual(p.veces, new Array(PAGOS).fill(1));
    assert.equal(p.deMas, 0);
  }
});

test('varios apagones suman, y uno al final ya no hace nada', () => {
  const p = correr('cero', [10, 5, PAGOS, 3]);
  assert.deepEqual(p.veces.slice(0, 11), [3, 3, 3, 3, 3, 2, 2, 2, 2, 2, 1]);
  assert.equal(p.deMas, montos.slice(0, 10).reduce((a, b) => a + b) + montos.slice(0, 5).reduce((a, b) => a + b));
  assert.equal(correr('corte', [19, 19, 21, 7, 1]).deMas, 0);
});

test('lo que no se ha guardado no cuenta como pagado', () => {
  const p = new Programa('corte');
  for (let i = 0; i < LOTE + 5; i++) p.paso();
  assert.deepEqual([p.pagados, p.sinGuardar], [LOTE, 5]);
  p.apagon();
  assert.deepEqual([p.pagados, p.sinGuardar, p.va], [LOTE, 0, LOTE]);
});

test('los montos son pesos enteros de 100 a 2,500', () => {
  assert.equal(montos.length, PAGOS);
  for (const m of montos) assert.ok(Number.isInteger(m) && m >= 100 && m <= 2500);
});
