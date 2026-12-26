import { PAGOS, Programa } from './simulacion.js';

const $ = (id) => document.getElementById(id);
const crear = (etiqueta, props = {}, ...hijos) => {
  const e = Object.assign(document.createElement(etiqueta), props);
  e.append(...hijos);
  return e;
};

// --- Descargo ---
const CLAVE = 'corte:descargo:v1';
const descargo = $('descargo');
let yaAcepto = false;
try { yaAcepto = localStorage.getItem(CLAVE) === 'si'; } catch { /* sin almacenamiento se pregunta cada vez */ }
$('acepto').addEventListener('change', (e) => { $('continuar').disabled = !e.target.checked; });
$('continuar').addEventListener('click', () => {
  yaAcepto = true;
  try { localStorage.setItem(CLAVE, 'si'); } catch { /* igual se puede usar */ }
  descargo.close();
});
descargo.addEventListener('cancel', (e) => !yaAcepto && e.preventDefault());
// Chrome cierra el diálogo con un segundo Escape aunque se cancele el primero.
descargo.addEventListener('close', () => !yaAcepto && descargo.showModal());
$('ver-descargo').addEventListener('click', () => {
  $('acepto').checked = yaAcepto;
  $('continuar').disabled = !yaAcepto;
  descargo.showModal();
});
if (!yaAcepto) descargo.showModal();

// --- Los tres programas ---
const pesos = (n) => n.toLocaleString('es-MX', { style: 'currency', currency: 'MXN', maximumFractionDigits: 0 });
const cuantos = (n) => `${n} ${n === 1 ? 'pago' : 'pagos'}`;
const CASOS = [
  { tipo: 'cero', nombre: 'Sin notas', que: 'Paga uno por uno. Si se apaga, empieza la lista desde el principio.' },
  { tipo: 'aparte', nombre: 'Notas aparte', que: 'Paga uno por uno y, cada 20, anota hasta dónde va.' },
  { tipo: 'corte', nombre: 'Corte', que: 'Guarda 20 pagos y su nota juntos, en una sola operación.' },
];
const paneles = CASOS.map((caso) => {
  const cuadros = Array.from({ length: PAGOS }, () => crear('i'));
  const lista = crear('div', { className: 'lista', role: 'img' }, ...cuadros);
  const pagados = crear('dd'), deMas = crear('dd'), fallo = crear('p', { className: 'fallo' });
  const raiz = crear('article', { className: 'programa' },
    crear('h2', { textContent: caso.nombre }), crear('p', { className: 'que', textContent: caso.que }), lista,
    crear('dl', {}, crear('div', {}, crear('dt', { textContent: 'Pagados' }), pagados), crear('div', {}, crear('dt', { textContent: 'Dinero de más' }), deMas)), fallo);
  raiz.dataset.tipo = caso.tipo;
  return { ...caso, raiz, lista, cuadros, pagados, deMas, fallo };
});
$('programas').append(...paneles.map((p) => p.raiz));

const POR_SEGUNDO = 30;
let fase = 'espera'; // espera → corriendo ⇄ apagado → terminado
let cortes = 0;
let reloj = 0;
let terminoEn = 0;

const veredicto = (p) => (p.repetidos ? `Pagó de más ${cuantos(p.repetidos)}.` : 'Cuadra: cada pago salió una vez.');

function dibujar() {
  for (const panel of paneles) {
    const p = panel.programa;
    panel.cuadros.forEach((c, i) => {
      const v = p.veces[i];
      const estado = v > 1 ? '2' : v ? '1' : i >= p.anotado && i < p.anotado + p.sinGuardar ? 's' : '0';
      if (c.dataset.v !== estado) c.dataset.v = estado;
      const texto = v > 1 ? String(v) : '';
      if (c.textContent !== texto) c.textContent = texto;
    });
    panel.lista.setAttribute('aria-label', `${p.pagados} de ${PAGOS} pagados, ${p.repetidos} de ellos más de una vez`);
    panel.pagados.textContent = `${p.pagados} de ${PAGOS}`;
    panel.deMas.textContent = pesos(p.deMas);
    panel.raiz.classList.toggle('mal', p.repetidos > 0);
    panel.fallo.textContent = p.listo ? veredicto(p) : '';
  }
}

function decir(boton, estado) {
  $('boton').textContent = boton;
  $('estado').textContent = estado;
}

function empezar() {
  for (const panel of paneles) panel.programa = new Programa(panel.tipo);
  cortes = 0;
  encender();
}

function encender() {
  fase = 'corriendo';
  document.body.classList.remove('apagado');
  decir('Cortar la luz', cortes ? 'Ya volvió la luz. Cada uno sigue desde donde recuerda.' : 'Los tres están pagando.');
  let antes = performance.now();
  reloj = setInterval(() => {
    // Por tiempo y no por vueltas: así va igual de rápido en cualquier equipo. Una pestaña dormida no adelanta de golpe.
    const tocan = Math.floor(((performance.now() - antes) / 1000) * POR_SEGUNDO);
    if (!tocan) return;
    const pasos = Math.min(tocan, 10);
    antes += (tocan * 1000) / POR_SEGUNDO;
    for (let i = 0; i < pasos; i++) for (const panel of paneles) panel.programa.paso();
    dibujar();
    if (paneles.every((panel) => panel.programa.listo)) terminar();
  }, 16);
}

function cortar() {
  clearInterval(reloj);
  fase = 'apagado';
  cortes++;
  document.body.classList.add('apagado');
  for (const panel of paneles) panel.programa.apagon();
  dibujar();
  decir('Encender de nuevo', 'Se fue la luz. Solo queda lo que estaba guardado.');
}

function terminar() {
  clearInterval(reloj);
  fase = 'terminado';
  terminoEn = performance.now();
  const mal = paneles.filter((panel) => panel.programa.repetidos);
  decir('Repetir', !cortes ? 'Terminaron bien los tres. Repite y córtales la luz a la mitad.'
    : mal.length ? `Terminó el cierre. ${mal.map((panel) => `${panel.nombre} pagó ${pesos(panel.programa.deMas)} de más`).join('. ')}. Corte cuadra.`
      : 'Esta vez cuadraron los tres, por suerte. Repite y corta en otro momento.');
}

$('boton').addEventListener('click', () => {
  if (fase === 'corriendo') return cortar();
  if (fase === 'apagado') return encender();
  // Quien iba a cortar la luz justo al terminar no quiere borrar el resultado.
  if (fase === 'terminado' && performance.now() - terminoEn < 700) return;
  empezar();
});

for (const panel of paneles) panel.programa = new Programa(panel.tipo);
dibujar();
