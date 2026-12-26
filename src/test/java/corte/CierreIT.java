package corte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CierreIT extends ConOracle {
    @Test
    void cierraVariosDiasSeguidos() throws Exception {
        Modelo modelo = sembrar(300);
        var esperado = new HashMap<String, String>();
        for (int dia = 1; dia <= 3; dia++) {
            // El tercer día trae otra vez los folios del primero: ninguno se paga dos veces.
            var pagos = Ejemplo.pagos(3000, 300, dia == 3 ? 1 : dia);
            String fecha = "2026-01-0" + dia;
            esperado.putAll(modelo.cerrar(fecha, pagos));
            Salida s = correr(cerrar(fecha, archivo("dia" + dia + ".csv", pagos), dia == 2 ? 1 + 999 : 7 * dia));
            assertThat(s.codigo()).as(s.texto()).isZero();
        }
        assertThat(reportes()).isEqualTo(esperado);
        assertThat(contar("pagos WHERE fecha = DATE '2026-01-03' AND estado = 'APLICADO'")).isZero();
        assertThat(db.queryForList("SELECT DISTINCT motivo FROM pagos WHERE motivo IS NOT NULL", String.class)).hasSize(6);
        revisarBase(modelo);
    }

    /** El saldo exacto alcanza, un centavo más no, y el dinero que entra sirve para el pago siguiente del mismo lote. */
    @Test
    void elSaldoAlcanzaHastaElUltimoCentavo() throws Exception {
        Modelo modelo = sembrar(50);
        var libres = Ejemplo.cuentas(50, 1).stream().filter(c -> !c.bloqueada() && c.saldo() > 0).toList();
        var a = libres.get(0);
        var b = libres.get(1);
        long todo = a.saldo() + b.saldo();
        var pagos = List.of(
                new Pago(2, "EXACTO", a.id(), b.id(), a.saldo()),
                new Pago(3, "VACIA", a.id(), b.id(), 1),
                new Pago(4, "DE-MAS", b.id(), a.id(), todo + 1),
                new Pago(5, "REGRESA", b.id(), a.id(), todo));
        Salida s = correr(cerrar("2026-09-01", archivo("pagos.csv", pagos), 10));
        assertThat(s.codigo()).as(s.texto()).isZero();
        assertThat(db.queryForList("SELECT estado FROM pagos ORDER BY renglon", String.class)).containsExactly("APLICADO", "RECHAZADO", "RECHAZADO", "APLICADO");
        assertThat(db.queryForObject("SELECT saldo FROM cuentas WHERE id = ?", Long.class, a.id())).isEqualTo(todo);
        assertThat(reportes()).isEqualTo(modelo.cerrar("2026-09-01", pagos));
        revisarBase(modelo);
    }

    @Test
    void soloUnoALaVez() throws Exception {
        Modelo modelo = sembrar(100);
        var pagos = Ejemplo.pagos(200, 100, 1);
        String[] orden = cerrar("2026-04-01", archivo("pagos.csv", pagos), 10);
        try (var otra = db.getDataSource().getConnection()) {
            otra.setAutoCommit(false);
            otra.createStatement().executeQuery("SELECT id FROM turno FOR UPDATE").next();
            Salida s = correr(orden);
            assertThat(s.codigo()).as(s.texto()).isEqualTo(2);
            assertThat(s.texto()).contains("Ya hay otro cierre en marcha");
            assertThat(contar("pagos")).isZero();
            otra.rollback();
        }
        var esperado = modelo.cerrar("2026-04-01", pagos);
        Process a = lanzar(carpeta.resolve("a.txt"), orden), b = lanzar(carpeta.resolve("b.txt"), orden);
        assertThat(List.of(a.waitFor(), b.waitFor())).containsExactly(0, 0);
        assertThat(Files.readString(carpeta.resolve("a.txt")) + Files.readString(carpeta.resolve("b.txt"))).containsOnlyOnce("Cerrado y cuadrado").containsOnlyOnce("Ya estaba cerrado");
        assertThat(reportes()).isEqualTo(esperado);
        revisarBase(modelo);
    }

    @Test
    void seNiegaCuandoAlguienDebeRevisar() throws Exception {
        Modelo modelo = sembrar(100);
        var pagos = Ejemplo.pagos(100, 100, 1);
        Path bueno = archivo("pagos.csv", pagos), otro = archivo("otro.csv", Ejemplo.pagos(100, 100, 2));
        // La carpeta de salida es un archivo: falla el último paso, con el dinero ya movido.
        Files.writeString(carpeta.resolve("salida"), "estorbo");
        Salida s = correr(cerrar("2026-05-02", bueno, 10));
        assertThat(s.codigo()).as(s.texto()).isEqualTo(1);
        assertThat(s.texto()).contains("Vuelve a correrlo");

        Files.delete(carpeta.resolve("salida"));
        s = correr(cerrar("2026-05-02", otro, 10));
        assertThat(s.codigo()).as(s.texto()).isEqualTo(2);
        assertThat(s.texto()).contains("El archivo cambió");

        assertThat(correr(cerrar("2026-05-02", bueno, 10)).codigo()).isZero();
        assertThat(reportes()).isEqualTo(modelo.cerrar("2026-05-02", pagos));
        s = correr(cerrar("2026-05-02", bueno, 10));
        assertThat(s.codigo()).as(s.texto()).isZero();
        assertThat(s.texto()).contains("Ya estaba cerrado");
        s = correr(cerrar("2026-05-02", otro, 10));
        assertThat(s.codigo()).as(s.texto()).isEqualTo(2);
        assertThat(s.texto()).contains("ya se cerró con otro archivo");
        s = correr(cerrar("2026-05-01", otro, 10));
        assertThat(s.codigo()).as(s.texto()).isEqualTo(2);
        assertThat(s.texto()).contains("Ya se cerró un día posterior: 2026-05-02");
        revisarBase(modelo);
    }

    @Test
    void noCierraSiFaltaUnCentavo() throws Exception {
        Modelo modelo = sembrar(100);
        var pagos = Ejemplo.pagos(500, 100, 1);
        String[] orden = cerrar("2026-06-01", archivo("pagos.csv", pagos), 10);
        // Alguien mueve un saldo por fuera a mitad del cierre: lo deja pasar un pago y le suma un centavo a una cuenta.
        db.execute("CREATE OR REPLACE TRIGGER mano AFTER INSERT ON saldos BEGIN UPDATE cuentas SET saldo = saldo + 1 WHERE id = 7; END;");
        Salida s = correr(orden);
        assertThat(s.codigo()).as(s.texto()).isEqualTo(2);
        assertThat(s.texto()).contains("No cuadra: 1 cuentas");
        assertThat(contar("cierres WHERE estado = 'ABIERTO'")).isEqualTo(1);
        assertThat(carpeta.resolve("salida")).doesNotExist();

        s = correr(cerrar("2026-06-02", archivo("otro.csv", pagos), 10));
        assertThat(s.codigo()).as(s.texto()).isEqualTo(2);
        assertThat(s.texto()).contains("Falta terminar el cierre del 2026-06-01");

        db.update("UPDATE cuentas SET saldo = saldo - 1 WHERE id = 7");
        assertThat(correr(orden).codigo()).isZero();
        assertThat(reportes()).isEqualTo(modelo.cerrar("2026-06-01", pagos));
        revisarBase(modelo);
    }

    /** Oracle rechaza un asiento a medio lote: no debe quedar nada de ese lote, y sí todo lo anterior. */
    @Test
    void unaFallaAMedioLoteNoDejaNadaAMedias() throws Exception {
        Modelo modelo = sembrar(100);
        var pagos = Ejemplo.pagos(500, 100, 1);
        String[] orden = cerrar("2026-07-01", archivo("pagos.csv", pagos), 100);
        assertThat(correr("cerrar", "--fecha=2026-07-01", "--archivo=no-esta.csv").codigo()).isEqualTo(2);
        db.execute("CREATE OR REPLACE TRIGGER falla BEFORE INSERT ON asientos FOR EACH ROW WHEN (new.renglon BETWEEN 240 AND 260) BEGIN RAISE_APPLICATION_ERROR(-20500, 'disco lleno'); END;");
        Salida s = correr(orden);
        assertThat(s.codigo()).as(s.texto()).isEqualTo(1);
        assertThat(contar("pagos WHERE estado <> 'PENDIENTE'")).isEqualTo(200);
        assertThat(contar("asientos")).isEqualTo(2 * contar("pagos WHERE estado = 'APLICADO'"));
        assertThat(contar("cuentas c WHERE saldo <> (SELECT inicial FROM saldos s WHERE s.cuenta = c.id) + (SELECT NVL(SUM(centavos), 0) FROM asientos a WHERE a.cuenta = c.id)")).isZero();

        // Todas las formas en que Spring Batch puede quedar anotado si la conexión murió antes de tiempo.
        for (String trabajo : List.of("STARTED", "UNKNOWN", "FAILED")) {
            for (String paso : List.of("STARTED", "UNKNOWN")) {
                db.update("UPDATE batch_job_execution SET status = ?, end_time = NULL WHERE job_execution_id = (SELECT MAX(job_execution_id) FROM batch_job_execution)", trabajo);
                db.update("UPDATE batch_step_execution SET status = ?, end_time = NULL WHERE step_execution_id = (SELECT MAX(step_execution_id) FROM batch_step_execution)", paso);
                s = correr(orden);
                assertThat(s.texto()).as(trabajo + " " + paso).contains("Vuelve a correrlo", "disco lleno");
                assertThat(contar("pagos WHERE estado <> 'PENDIENTE'")).isEqualTo(200);
            }
        }

        db.execute("DROP TRIGGER falla");
        assertThat(correr(orden).codigo()).isZero();
        assertThat(reportes()).isEqualTo(modelo.cerrar("2026-07-01", pagos));
        revisarBase(modelo);
    }

    /** Descompone a mano un día bueno, de una forma a la vez, y pide cuadrarlo. */
    @Test
    void cuadrarEncuentraCadaDescuadre() throws Exception {
        sembrar(100);
        assertThat(correr(cerrar("2026-08-01", archivo("pagos.csv", Ejemplo.pagos(500, 100, 1)), 100)).codigo()).isZero();
        db.update("UPDATE cierres SET estado = 'ABIERTO'");
        String uno = "(SELECT MIN(renglon) FROM pagos WHERE estado = 'APLICADO')", malo = "(SELECT MIN(renglon) FROM pagos WHERE motivo = 'SIN_FONDOS')";
        var danos = Map.of(
                "DELETE FROM pagos WHERE renglon = " + malo, 20009,
                "UPDATE pagos SET centavos = centavos + 1 WHERE renglon = " + malo, 20009,
                "UPDATE pagos SET estado = 'PENDIENTE', motivo = NULL WHERE renglon = " + malo, 20010,
                "DELETE FROM asientos WHERE renglon = " + uno, 20011,
                "DELETE FROM asientos WHERE centavos < 0 AND renglon = " + uno, 20011,
                "UPDATE asientos SET centavos = centavos * 2 WHERE renglon = " + uno, 20011,
                "INSERT INTO asientos SELECT fecha, renglon, origen, 5 FROM pagos WHERE renglon = " + malo, 20011,
                "INSERT INTO asientos SELECT p.fecha, p.renglon, c.id, 5 FROM pagos p JOIN cuentas c ON c.id = (SELECT MIN(id) FROM cuentas WHERE id NOT IN (p.origen, p.destino)) WHERE renglon = " + malo, 20011,
                "UPDATE cuentas SET saldo = saldo + 1 WHERE id = 7", 20012);
        try (var c = db.getDataSource().getConnection(); var s = c.createStatement()) {
            c.setAutoCommit(false);
            for (var dano : danos.entrySet()) {
                assertThat(s.executeUpdate(dano.getKey())).as(dano.getKey()).isPositive();
                assertThatThrownBy(() -> s.execute("CALL cierre.cuadrar(DATE '2026-08-01')")).as(dano.getKey())
                        .isInstanceOfSatisfying(java.sql.SQLException.class, e -> assertThat(e.getErrorCode()).isEqualTo(dano.getValue()));
                c.rollback();
            }
            s.execute("CALL cierre.cuadrar(DATE '2026-08-01')");
            assertThatThrownBy(() -> s.execute("DECLARE n PLS_INTEGER; BEGIN n := cierre.aplicar_lote(DATE '2026-08-01', 10); END;")).hasMessageContaining("ya está cerrado");
        }
    }

    @Test
    void explicaComoUsarse() throws Exception {
        assertThat(correr()).satisfies(s -> { assertThat(s.codigo()).as(s.texto()).isEqualTo(2); assertThat(s.texto()).contains("Uso:"); });
        assertThat(correr("cerrar", "--fecha=ayer", "--archivo=x").texto()).contains("La fecha va como");
        assertThat(correr("cerrar", "--fecha=2026-01-01", "--archivo=x", "--lote=0").texto()).contains("--lote va de 1 a 10000");
        assertThat(correr("cerrar", "--fecha=2026-01-01").texto()).contains("Falta --archivo");
    }
}
