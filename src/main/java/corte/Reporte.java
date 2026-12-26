package corte;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import org.springframework.jdbc.core.JdbcTemplate;

/** Escribe qué pasó con cada pago y cómo quedó cada cuenta. */
final class Reporte {
    private interface Fila {
        String texto(ResultSet r) throws SQLException;
    }

    private final JdbcTemplate db;

    Reporte(JdbcTemplate db) {
        this.db = db;
    }

    void escribir(LocalDate fecha, Path carpeta) throws IOException {
        Files.createDirectories(carpeta);
        guardar(carpeta.resolve("pagos-" + fecha + ".csv"), "renglon,folio,estado,motivo", fecha,
                "SELECT renglon, folio, estado, motivo FROM pagos WHERE fecha = ? ORDER BY renglon",
                r -> r.getInt(1) + "," + r.getString(2) + "," + r.getString(3) + "," + (r.getString(4) == null ? "" : r.getString(4)));
        guardar(carpeta.resolve("saldos-" + fecha + ".csv"), "cuenta,inicial,final", fecha,
                "SELECT cuenta, inicial, final FROM saldos WHERE fecha = ? ORDER BY cuenta",
                r -> r.getInt(1) + "," + r.getLong(2) + "," + r.getLong(3));
    }

    /** Se escribe con otro nombre y al final se renombra: nadie puede leer un reporte a medias. */
    private void guardar(Path destino, String encabezado, LocalDate fecha, String sql, Fila fila) throws IOException {
        Path temporal = destino.resolveSibling(destino.getFileName() + ".parcial");
        try (var w = Files.newBufferedWriter(temporal)) {
            w.write(encabezado + "\n");
            db.query(sql, r -> {
                try {
                    w.write(fila.texto(r) + "\n");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, Date.valueOf(fecha));
        }
        try (var canal = FileChannel.open(temporal, StandardOpenOption.WRITE)) {
            canal.force(true);
        }
        Files.move(temporal, destino, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
