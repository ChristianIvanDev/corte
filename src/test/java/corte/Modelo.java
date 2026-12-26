package corte;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** El mismo cierre, hecho aparte de la forma más simple posible: sin base de datos, sin lotes y sin cortes. */
final class Modelo {
    final Map<Integer, Long> saldos = new TreeMap<>();
    private final Set<Integer> bloqueadas = new HashSet<>();
    private final Set<String> folios = new HashSet<>();

    Modelo(List<Ejemplo.Cuenta> cuentas) {
        for (var c : cuentas) {
            saldos.put(c.id(), c.saldo());
            if (c.bloqueada()) bloqueadas.add(c.id());
        }
    }

    /** Devuelve los dos reportes que se esperan. */
    Map<String, String> cerrar(String fecha, List<Pago> pagos) {
        var antes = new HashMap<>(saldos);
        var reporte = new StringBuilder("renglon,folio,estado,motivo\n");
        for (Pago p : pagos) {
            String motivo = motivo(p);
            if (motivo.isEmpty()) {
                saldos.merge(p.origen(), -p.centavos(), Long::sum);
                saldos.merge(p.destino(), p.centavos(), Long::sum);
            }
            reporte.append(p.renglon()).append(',').append(p.folio()).append(motivo.isEmpty() ? ",APLICADO," : ",RECHAZADO,").append(motivo).append('\n');
        }
        var finales = new StringBuilder("cuenta,inicial,final\n");
        saldos.forEach((id, saldo) -> finales.append(id).append(',').append(antes.get(id)).append(',').append(saldo).append('\n'));
        return Map.of("pagos-" + fecha + ".csv", reporte.toString(), "saldos-" + fecha + ".csv", finales.toString());
    }

    private String motivo(Pago p) {
        if (!folios.add(p.folio())) return "FOLIO_REPETIDO";
        if (p.origen() == p.destino()) return "MISMA_CUENTA";
        if (!saldos.containsKey(p.origen())) return "SIN_CUENTA_ORIGEN";
        if (!saldos.containsKey(p.destino())) return "SIN_CUENTA_DESTINO";
        if (bloqueadas.contains(p.origen()) || bloqueadas.contains(p.destino())) return "CUENTA_BLOQUEADA";
        return saldos.get(p.origen()) < p.centavos() ? "SIN_FONDOS" : "";
    }
}
