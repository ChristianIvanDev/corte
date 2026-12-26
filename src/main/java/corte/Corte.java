package corte;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.JdbcTemplate;

/** Sale con 0 si cerró, 1 si se interrumpió y conviene repetirlo, y 2 si alguien tiene que revisar. */
@SpringBootApplication
public class Corte implements ApplicationRunner, ExitCodeGenerator {
    private static final String USO = """
            Uso:
              corte cerrar --fecha=2026-12-24 --archivo=pagos.csv [--salida=salida] [--lote=1000]
              corte ejemplo --archivo=pagos.csv [--cuentas=5000] [--pagos=100000] [--semilla=1]""";

    private final Cierre cierre;
    private final JdbcTemplate db;
    private int salida;

    Corte(Cierre cierre, JdbcTemplate db) {
        this.cierre = cierre;
        this.db = db;
    }

    public static void main(String[] args) {
        System.exit(SpringApplication.exit(SpringApplication.run(Corte.class, args)));
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            switch (args.getNonOptionArgs().isEmpty() ? "" : args.getNonOptionArgs().getFirst()) {
                case "cerrar" -> {
                    LocalDate fecha = LocalDate.parse(opcion(args, "fecha", null));
                    long antes = System.nanoTime();
                    boolean nuevo = cierre.correr(fecha, Path.of(opcion(args, "archivo", null)), Path.of(opcion(args, "salida", "salida")), entero(args, "lote", 1000, 10_000));
                    if (nuevo) System.out.printf("Cerrado y cuadrado: %s, en %.1f segundos.%n", fecha, (System.nanoTime() - antes) / 1e9);
                    else System.out.println("Ya estaba cerrado: " + fecha + ".");
                }
                case "ejemplo" -> {
                    int cuentas = entero(args, "cuentas", 5000, 1_000_000);
                    int semilla = entero(args, "semilla", 1, 1_000_000);
                    Ejemplo.sembrar(db, Ejemplo.cuentas(cuentas, semilla));
                    Ejemplo.escribir(Ejemplo.pagos(entero(args, "pagos", 100_000, 10_000_000), cuentas, semilla), Path.of(opcion(args, "archivo", null)));
                }
                default -> throw new Negativa(USO);
            }
        } catch (Negativa e) {
            System.err.println(e.getMessage());
            salida = 2;
        } catch (DateTimeParseException e) {
            System.err.println("La fecha va como 2026-12-24.");
            salida = 2;
        } catch (Exception e) {
            System.err.println(e.getMessage());
            for (Throwable c = e.getCause(); c != null; c = c.getCause()) System.err.println("  " + c);
            salida = 1;
        }
    }

    private static String opcion(ApplicationArguments args, String nombre, String siFalta) {
        var valores = args.getOptionValues(nombre);
        if (valores != null && valores.size() == 1 && !valores.getFirst().isBlank()) return valores.getFirst();
        if (siFalta == null || valores != null) throw new Negativa("Falta --" + nombre + ".\n" + USO);
        return siFalta;
    }

    private static int entero(ApplicationArguments args, String nombre, int siFalta, int maximo) {
        String texto = opcion(args, nombre, String.valueOf(siFalta));
        if (!texto.matches("[1-9][0-9]{0,8}") || Integer.parseInt(texto) > maximo) throw new Negativa("--" + nombre + " va de 1 a " + maximo + ".");
        return Integer.parseInt(texto);
    }

    @Override
    public int getExitCode() {
        return salida;
    }
}
