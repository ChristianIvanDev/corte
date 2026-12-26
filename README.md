# Corte

**El cierre nocturno de un banco que se puede interrumpir a la mitad sin pagar dos veces.** Java 21, Spring Batch y Oracle (PL/SQL).

*A nightly bank settlement that can be killed halfway and never pays twice.*

**[Córtale la luz en el navegador](https://christianivandev.github.io/corte/)**: una simulación compara tres formas de programarlo.

![Tres programas pagan la misma lista después de tres apagones; solo Corte no pagó de más](docs/claro.png)

## Qué hace

Recibe el archivo de pagos del día, mueve el dinero entre cuentas y entrega dos reportes: qué pasó con cada pago y cómo quedó cada saldo.

| Paso | Qué hace | Si se corta aquí |
| --- | --- | --- |
| Abrir | Revisa el archivo completo y guarda los saldos iniciales | Se repite |
| Cargar | Pasa los pagos a Oracle, de mil en mil | Sigue después del último renglón guardado |
| Aplicar | Mueve el dinero por lotes, en el orden del archivo | El lote a medias desaparece y se hace completo después |
| Cuadrar | Comprueba que no sobre ni falte un centavo | Se repite |
| Reportar | Escribe los archivos y al final les pone su nombre | Se repite; nunca queda un reporte a medias |

Un pago se rechaza, con su motivo, si el folio ya se usó cualquier día, las cuentas no existen, son la misma o están bloqueadas, o no alcanza el saldo.

## Por qué no paga dos veces

- **El pago y la nota van juntos.** Los saldos, los asientos y el estado de cada pago del lote se guardan en una sola transacción.
- **La base no lo permite.** La llave de `asientos` impide que un pago toque dos veces la misma cuenta, aunque el programa se equivoque.
- **Uno a la vez.** El proceso bloquea un renglón mientras vive. Si muere, Oracle lo suelta.
- **El archivo no puede cambiar.** Se guarda su huella: si alguien lo edita a medio cierre, se niega a seguir.

## Usarlo

Necesita Java 21, Maven y un usuario vacío de Oracle con permiso para crear tablas, secuencias y procedimientos.

```bash
docker run -d -p 1521:1521 -e ORACLE_PASSWORD=prueba -e APP_USER=corte -e APP_USER_PASSWORD=prueba gvenzl/oracle-free:23.26.4-slim-faststart
mvn package -DskipTests
export CORTE_DB_URL=jdbc:oracle:thin:@localhost:1521/FREEPDB1 CORTE_DB_USUARIO=corte CORTE_DB_CLAVE=prueba

java -jar target/corte.jar ejemplo --archivo=pagos.csv                        # inventa 5,000 cuentas y 100,000 pagos
java -jar target/corte.jar cerrar --fecha=2026-12-24 --archivo=pagos.csv      # ciérralo con Ctrl+C y repite la orden
```

Termina con `0` si cerró o ya estaba cerrado con ese archivo, `1` si se interrumpió y basta con repetir la orden, y `2` si una persona debe revisar.

El archivo lleva montos en centavos y termina con el total, para notar si llegó incompleto:

```csv
folio,origen,destino,centavos
P1-1,3985,2588,125000
P1-2,1948,4449,78000
TOTAL,2,203000
```

## Cómo se comprueba

`mvn verify` corre el programa real, como otro proceso, contra Oracle en un contenedor:

- Lo mata una y otra vez en momentos al azar mientras paga 20,000 movimientos. Exige que haya cortes al cargar y al aplicar.
- Le quita todas las conexiones de la base a la mitad.
- Provoca una falla dentro de un lote y revisa que no quede nada de él.
- Descompone un día ya cerrado de nueve formas y exige que «cuadrar» las encuentre todas.
- Compara cada pago y cada saldo con un [cálculo aparte](src/test/java/corte/Modelo.java), sin base de datos ni lotes.

## Límites

- Es un proyecto de demostración: no se conecta con ningún banco ni usa un formato bancario real.
- Si se apaga el servidor completo, Oracle puede tardar en notar que la conexión murió. Mientras tanto responde «ya hay otro cierre en marcha».
- En los equipos de GitHub, 100,000 pagos entre 5,000 cuentas tardaron 16 segundos, en una sola medición. Los pagos se aplican uno tras otro porque el orden importa: repartirlos entre varios procesos cambiaría cuáles tienen fondos.

Por qué está hecho así: [DECISIONES.md](DECISIONES.md).

## Licencia

MIT. Las tablas de `V1__spring_batch.sql` vienen de Spring Batch (Apache-2.0). El conector y Oracle Database Free se descargan aparte y tienen las condiciones gratuitas de Oracle. Las tipografías de la página, Besley e Instrument Sans, usan la OFL.

El programa se ofrece sin garantía. No lo uses para mover dinero real sin una revisión propia: quien lo usa responde por el resultado.
