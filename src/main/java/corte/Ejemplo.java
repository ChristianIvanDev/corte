package corte;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.springframework.jdbc.core.JdbcTemplate;

/** Cuentas y pagos inventados, siempre iguales para la misma semilla. Uno de cada veinte pagos trae algún problema. */
final class Ejemplo {
    record Cuenta(int id, long saldo, boolean bloqueada) {}

    private Ejemplo() {}

    static List<Cuenta> cuentas(int cuantas, long semilla) {
        var azar = new Random(semilla);
        var lista = new ArrayList<Cuenta>();
        for (int id = 1; id <= cuantas; id++) lista.add(new Cuenta(id, 100L * azar.nextInt(20_000), azar.nextInt(50) == 0));
        return lista;
    }

    static List<Pago> pagos(int cuantos, int cuentas, long semilla) {
        var azar = new Random(semilla + 1);
        var lista = new ArrayList<Pago>();
        for (int i = 0; i < cuantos; i++) {
            String folio = "P" + semilla + "-" + (i + 1);
            int origen = 1 + azar.nextInt(cuentas);
            int destino = 1 + azar.nextInt(cuentas);
            long centavos = 100L * (1 + azar.nextInt(2_500));
            switch (azar.nextInt(80)) {
                case 0 -> folio = lista.isEmpty() ? folio : lista.get(azar.nextInt(lista.size())).folio();
                case 1 -> destino = origen;
                case 2 -> destino = cuentas + 1 + azar.nextInt(9);
                case 3 -> origen = cuentas + 1 + azar.nextInt(9);
                default -> { }
            }
            lista.add(new Pago(i + 2, folio, origen, destino, centavos));
        }
        return lista;
    }

    static void escribir(List<Pago> pagos, Path archivo) throws IOException {
        try (var w = Files.newBufferedWriter(archivo)) {
            w.write(Pago.ENCABEZADO + "\n");
            for (Pago p : pagos) w.write(p.folio() + "," + p.origen() + "," + p.destino() + "," + p.centavos() + "\n");
            w.write("TOTAL," + pagos.size() + "," + pagos.stream().mapToLong(Pago::centavos).sum() + "\n");
        }
    }

    /** Solo crea cuentas si no hay ninguna: nunca toca las que ya existen. */
    static void sembrar(JdbcTemplate db, List<Cuenta> cuentas) {
        if (db.queryForObject("SELECT COUNT(*) FROM cuentas", Integer.class) > 0) throw new Negativa("Ya hay cuentas en la base; el ejemplo necesita una vacía.");
        db.batchUpdate("INSERT INTO cuentas (id, saldo, bloqueada) VALUES (?, ?, ?)",
                cuentas.stream().map(c -> new Object[] {c.id(), c.saldo(), c.bloqueada() ? 1 : 0}).toList());
    }
}
