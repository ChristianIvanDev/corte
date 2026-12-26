package corte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.oracle.OracleContainer;

/** Corre el programa de verdad, como otro proceso, contra Oracle. Cada prueba usa un usuario nuevo y vacío. */
class CierreIT {
    static final OracleContainer ORACLE = new OracleContainer("gvenzl/oracle-free:23.26.4-slim-faststart");
    static JdbcTemplate sistema;
    static int siguiente;

    @TempDir Path carpeta;
    String usuario;
    JdbcTemplate db;

    record Salida(int codigo, String texto) {}

    @BeforeAll
    static void encender() {
        ORACLE.start();
        sistema = conectar("system");
    }

    static JdbcTemplate conectar(String usuario) {
        return new JdbcTemplate(new DriverManagerDataSource(ORACLE.getJdbcUrl(), usuario, ORACLE.getPassword()));
    }

    @BeforeEach
    void usuarioNuevo() {
        usuario = "PRUEBA" + ++siguiente;
        sistema.execute("CREATE USER " + usuario + " IDENTIFIED BY \"" + ORACLE.getPassword() + "\" DEFAULT TABLESPACE users QUOTA UNLIMITED ON users");
        sistema.execute("GRANT CREATE SESSION, CREATE TABLE, CREATE SEQUENCE, CREATE PROCEDURE, CREATE TRIGGER TO " + usuario);
        db = conectar(usuario);
    }

    Process lanzar(Path bitacora, String... args) throws Exception {
        var orden = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-XX:TieredStopAtLevel=1", "-jar", "target/corte.jar"));
        orden.addAll(List.of(args));
        var p = new ProcessBuilder(orden).redirectErrorStream(true).redirectOutput(bitacora.toFile());
        p.environment().putAll(Map.of("CORTE_DB_URL", ORACLE.getJdbcUrl(), "CORTE_DB_USUARIO", usuario, "CORTE_DB_CLAVE", ORACLE.getPassword()));
        return p.start();
    }

    Salida correr(String... args) throws Exception {
        Path bitacora = Files.createTempFile(carpeta, "bitacora", ".txt");
        Process p = lanzar(bitacora, args);
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new AssertionError("No terminó: " + Files.readString(bitacora));
        }
        return new Salida(p.exitValue(), Files.readString(bitacora));
    }

    String[] cerrar(String fecha, Path archivo, int lote) {
        return new String[] {"cerrar", "--fecha=" + fecha, "--archivo=" + archivo, "--salida=" + carpeta.resolve("salida"), "--lote=" + lote};
    }

    Path archivo(String nombre, List<Pago> pagos) throws Exception {
        Path ruta = carpeta.resolve(nombre);
        Ejemplo.escribir(pagos, ruta);
        return ruta;
    }

    /** Crea las tablas y las cuentas. */
    Modelo sembrar(int cuentas) throws Exception {
        assertThat(correr("ejemplo", "--archivo=" + carpeta.resolve("x.csv"), "--cuentas=" + cuentas, "--pagos=1").codigo()).isZero();
        return new Modelo(Ejemplo.cuentas(cuentas, 1));
    }

    Map<String, String> reportes() throws Exception {
        var todos = new HashMap<String, String>();
        try (var lista = Files.list(carpeta.resolve("salida"))) {
            for (Path p : lista.toList()) todos.put(p.getFileName().toString(), Files.readString(p));
        }
        return todos;
    }

    int contar(String tabla) {
        return db.queryForObject("SELECT COUNT(*) FROM " + tabla, Integer.class);
    }

    /** Lo que quedó en la base, contado sin usar el paquete. */
    void revisarBase(Modelo modelo) {
        var saldos = new HashMap<Integer, Long>();
        db.query("SELECT id, saldo FROM cuentas", r -> { saldos.put(r.getInt(1), r.getLong(2)); });
        assertThat(saldos).isEqualTo(modelo.saldos);
        assertThat(db.queryForObject("SELECT NVL(SUM(centavos), 0) FROM asientos", Long.class)).isZero();
        assertThat(contar("asientos")).isEqualTo(2 * contar("pagos WHERE estado = 'APLICADO'"));
        assertThat(contar("cierres WHERE estado <> 'CERRADO'")).isZero();
    }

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

    /** Lo mata una y otra vez en momentos al azar, hasta que termina. */
    @Test
    void lePuedenQuitarLaCorriente() throws Exception {
        Modelo modelo = sembrar(500);
        var pagos = Ejemplo.pagos(20_000, 500, 1);
        var esperado = modelo.cerrar("2026-02-01", pagos);
        String[] orden = cerrar("2026-02-01", archivo("pagos.csv", pagos), 50);
        long semilla = System.nanoTime();
        System.out.println("Semilla de los cortes: " + semilla);
        var azar = new Random(semilla);

        int alCargar = 0, alAplicar = 0, cortes = 0;
        Path bitacora = carpeta.resolve("cortes.txt");
        while (true) {
            assertThat(cortes).as("debe avanzar en cada intento").isLessThan(60);
            int cargadosAntes = cortes == 0 ? 0 : contar("pagos");
            int aplicadosAntes = cortes == 0 ? 0 : contar("pagos WHERE estado <> 'PENDIENTE'");
            Process p = lanzar(bitacora, orden);
            // Espera a que avance algo y lo mata un instante después.
            while (p.isAlive() && contar("pagos") == cargadosAntes && contar("pagos WHERE estado <> 'PENDIENTE'") == aplicadosAntes) Thread.sleep(5);
            if (!p.waitFor(azar.nextInt(400), TimeUnit.MILLISECONDS)) p.destroyForcibly();
            int codigo = p.waitFor();
            if (codigo == 0) break;
            assertThat(Files.readString(bitacora)).doesNotContain("Exception", "No cuadra");
            cortes++;
            int cargados = contar("pagos"), vistos = contar("pagos WHERE estado <> 'PENDIENTE'");
            if (cargados > 0 && cargados < pagos.size()) alCargar++;
            if (vistos > 0 && vistos < pagos.size()) alAplicar++;
            assertThat(cargados % 1000).as("lotes enteros al cargar").isZero();
            assertThat(vistos % 50).as("lotes enteros al aplicar").isZero();
            assertThat(db.queryForObject("SELECT NVL(SUM(centavos), 0) FROM asientos", Long.class)).isZero();
        }
        System.out.println("Cortes: " + cortes + ", al cargar " + alCargar + ", al aplicar " + alAplicar);
        assertThat(alCargar).as("algún corte al cargar").isPositive();
        assertThat(alAplicar).as("algún corte al aplicar").isPositive();
        assertThat(reportes()).isEqualTo(esperado);
        revisarBase(modelo);
    }

    /** El programa sigue vivo, pero Oracle le tira las conexiones. */
    @Test
    void lePuedenQuitarLaBase() throws Exception {
        Modelo modelo = sembrar(500);
        var pagos = Ejemplo.pagos(10_000, 500, 1);
        var esperado = modelo.cerrar("2026-03-01", pagos);
        String[] orden = cerrar("2026-03-01", archivo("pagos.csv", pagos), 20);
        Path bitacora = carpeta.resolve("cortes.txt");
        int cortes = 0;
        for (int i = 0; i < 6; i++) {
            int antes = i == 0 ? 0 : contar("asientos");
            Process p = lanzar(bitacora, orden);
            while (p.isAlive() && contar("asientos") == antes) Thread.sleep(5);
            for (var s : sistema.queryForList("SELECT sid || ',' || serial# FROM v$session WHERE username = ?", String.class, usuario)) {
                try {
                    sistema.execute("ALTER SYSTEM KILL SESSION '" + s + "' IMMEDIATE");
                } catch (org.springframework.dao.DataAccessException e) {
                    System.out.println("Al tirar la sesión " + s + ": " + e.getMessage()); // Quizá ya se había ido.
                }
            }
            assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
            System.out.println("Sin base: salió con " + p.exitValue() + ". " + Files.readString(bitacora).lines().findFirst().orElse(""));
            if (p.exitValue() == 0) break;
            assertThat(p.exitValue()).as(Files.readString(bitacora)).isEqualTo(1);
            cortes++;
        }
        assertThat(cortes).isPositive();
        Salida s = correr(orden);
        assertThat(s.codigo()).as(s.texto()).isIn(0, 2);
        assertThat(reportes()).isEqualTo(esperado);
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
        assertThat(List.of(a.waitFor(), b.waitFor())).containsExactlyInAnyOrder(0, 2);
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
        assertThat(s.codigo()).as(s.texto()).isEqualTo(2);
        assertThat(s.texto()).contains("ya está cerrado");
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
