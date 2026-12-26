package corte;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.oracle.OracleContainer;

/** Corre el programa de verdad, como otro proceso, contra Oracle. Cada prueba usa un usuario nuevo y vacío. */
abstract class ConOracle {
    static final OracleContainer ORACLE = new OracleContainer("gvenzl/oracle-free:23.26.4-slim-faststart").withStartupTimeout(Duration.ofMinutes(4));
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
}
