package corte;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import javax.sql.DataSource;

/**
 * Permiso para ser el único cierre en marcha. Es un renglón bloqueado en una conexión aparte:
 * si el proceso muere, Oracle nota que la conexión se perdió y lo suelta. Nadie tiene que limpiar nada.
 */
final class Turno implements AutoCloseable {
    // «Se acabó la espera por un renglón bloqueado». Según la versión, Oracle usa uno u otro.
    private static final Set<Integer> OCUPADO = Set.of(54, 30006);
    private final Connection conexion;

    private Turno(Connection conexion) {
        this.conexion = conexion;
    }

    static Turno tomar(DataSource datos, int segundos) throws SQLException {
        Connection c = datos.getConnection();
        try (var s = c.createStatement()) {
            c.setAutoCommit(false);
            s.executeQuery("SELECT id FROM turno WHERE id = 1 FOR UPDATE WAIT " + segundos).next();
            return new Turno(c);
        } catch (SQLException e) {
            c.close();
            if (OCUPADO.contains(e.getErrorCode())) throw new Negativa("Ya hay otro cierre en marcha.");
            throw e;
        }
    }

    @Override
    public void close() throws SQLException {
        try (conexion) {
            conexion.rollback();
        }
    }
}
