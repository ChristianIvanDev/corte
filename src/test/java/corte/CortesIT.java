package corte;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Interrumpe el programa en momentos al azar. */
class CortesIT extends ConOracle {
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
            boolean solo = p.waitFor(azar.nextInt(400), TimeUnit.MILLISECONDS);
            if (!solo) p.destroyForcibly();
            int codigo = p.waitFor();
            if (solo) assertThat(codigo).as(Files.readString(bitacora)).isZero();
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
        assertThat(s.codigo()).as(s.texto()).isZero();
        assertThat(reportes()).isEqualTo(esperado);
        revisarBase(modelo);
    }
}
