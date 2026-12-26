// Tres formas de programar el mismo cierre. Solo cambia cuándo se anota hasta dónde va.
export const PAGOS = 240;
export const LOTE = 20;

/** Pagos inventados, siempre los mismos, de 100 a 2,500 pesos. */
export const montos = Array.from({ length: PAGOS }, (_, i) => 100 + ((i * 7919 + 1231) % 49) * 50);

export class Programa {
  /** @param {'cero' | 'aparte' | 'corte'} tipo */
  constructor(tipo) {
    this.tipo = tipo;
    this.veces = new Array(PAGOS).fill(0); // Cuántas veces salió el dinero de cada pago.
    this.anotado = 0; // Lo único que se recuerda después de un apagón.
    this.va = 0;
  }

  get listo() { return this.va === PAGOS; }
  /** Los pagos del lote que todavía no se guarda. Los otros dos programas guardan cada pago al momento. */
  get sinGuardar() { return this.tipo === 'corte' ? this.va - this.anotado : 0; }
  get repetidos() { return this.veces.filter((v) => v > 1).length; }
  get pagados() { return this.veces.filter((v) => v > 0).length; }
  get deMas() { return this.veces.reduce((suma, v, i) => suma + Math.max(0, v - 1) * montos[i], 0); }

  /** Hace un pago. */
  paso() {
    if (this.listo) return;
    if (this.tipo !== 'corte') this.veces[this.va]++;
    this.va++;
    if (this.va % LOTE || this.tipo === 'cero') return;
    // Aquí está la diferencia: «corte» guarda los pagos y la nota juntos.
    if (this.tipo === 'corte') for (let i = this.anotado; i < this.va; i++) this.veces[i]++;
    this.anotado = this.va;
  }

  /** Se va la luz: se pierde todo lo que no estaba guardado y habrá que seguir desde la nota. */
  apagon() {
    if (!this.listo) this.va = this.anotado;
  }
}
