package corte;

import java.nio.file.Path;
import java.sql.Date;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.batch.infrastructure.item.file.FlatFileItemReader;
import org.springframework.batch.infrastructure.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * El cierre de un día, en cinco pasos. Cada lote de pagos y la nota de que ya se hicieron se guardan en la misma transacción:
 * o quedan las dos cosas o no queda ninguna. Por eso se puede cortar en cualquier momento y volver a empezar.
 */
@Component
class Cierre {
    static final String NOMBRE = "cierre";
    private static final int CARGA = 1000;
    private static final int ESPERA_TURNO = 10;

    private final JobRepository notas;
    private final JobOperator operador;
    private final PlatformTransactionManager tx;
    private final DataSource datos;
    private final JdbcTemplate db;

    Cierre(JobRepository notas, JobOperator operador, PlatformTransactionManager tx, DataSource datos) {
        this.notas = notas;
        this.operador = operador;
        this.tx = tx;
        this.datos = datos;
        this.db = new JdbcTemplate(datos);
        this.db.setFetchSize(1000);
    }

    /** Hace el cierre completo o sigue donde se quedó. Devuelve `false` si ya estaba hecho con este mismo archivo. */
    boolean correr(LocalDate fecha, Path archivo, Path salida, int lote) throws Exception {
        try (var turno = Turno.tomar(datos, ESPERA_TURNO)) {
            var parametros = new JobParametersBuilder().addString("fecha", fecha.toString()).toJobParameters();
            retomar(parametros);
            JobExecution vuelta;
            try {
                vuelta = operador.start(trabajo(fecha, archivo, salida, lote), parametros);
            } catch (JobInstanceAlreadyCompleteException e) {
                // El corte pudo llegar justo después de cerrar. Repetir la orden no es un error; pedirlo con otro archivo sí.
                String huella = db.queryForObject("SELECT huella FROM cierres WHERE fecha = ?", String.class, Date.valueOf(fecha));
                if (Archivo.revisar(archivo).huella().equals(huella)) return false;
                throw new Negativa("El " + fecha + " ya se cerró con otro archivo.");
            }
            if (vuelta.getStatus() != BatchStatus.COMPLETED) throw causa(vuelta);
            return true;
        }
    }

    /**
     * Un proceso que muere de golpe no alcanza a anotar que falló: queda «en marcha» para siempre y Spring Batch
     * no deja repetirlo. Como aquí ya tenemos el turno, sabemos que está muerto.
     * Si la conexión se perdió justo al guardar, lo deja como «desconocido», o deja
     * un paso «en marcha» dentro de un trabajo fallido, y tampoco deja repetirlo. Pero no hay nada
     * que averiguar: lo que se guardó está en las tablas, y de ahí se sigue.
     */
    private void retomar(JobParameters parametros) {
        for (JobExecution e : notas.findRunningJobExecutions(NOMBRE)) operador.recover(e);
        JobExecution ultima = notas.getLastJobExecution(NOMBRE, parametros);
        if (ultima == null) return;
        for (StepExecution paso : ultima.getStepExecutions()) {
            if (paso.getStatus() != BatchStatus.UNKNOWN && !paso.getStatus().isRunning()) continue;
            paso.setStatus(BatchStatus.FAILED);
            notas.update(paso);
        }
        if (ultima.getStatus() != BatchStatus.UNKNOWN) return;
        ultima.setStatus(BatchStatus.FAILED);
        notas.update(ultima);
    }

    private Job trabajo(LocalDate fecha, Path archivo, Path salida, int lote) {
        return new JobBuilder(NOMBRE, notas)
                .start(abrir(fecha, archivo))
                .next(cargar(fecha, archivo))
                .next(aplicar(fecha, lote))
                .next(cuadrar(fecha))
                .next(reportar(fecha, salida))
                .build();
    }

    /** Se repite en cada intento: así se nota si cambiaron el archivo a medio cierre. */
    private Step abrir(LocalDate fecha, Path archivo) {
        return new StepBuilder("abrir", notas).tasklet((paso, contexto) -> {
            var a = Archivo.revisar(archivo);
            db.update("CALL cierre.abrir(?, ?, ?, ?)", Date.valueOf(fecha), a.huella(), a.pagos(), a.centavos());
            return RepeatStatus.FINISHED;
        }, tx).allowStartIfComplete(true).build();
    }

    private Step cargar(LocalDate fecha, Path archivo) {
        // Los lotes entran completos y en orden: el último renglón guardado dice hasta dónde va. No hay otra nota que pueda contradecirlo.
        int cargados = db.queryForObject("SELECT NVL(MAX(renglon), 0) FROM pagos WHERE fecha = ?", Integer.class, Date.valueOf(fecha));
        FlatFileItemReader<Object> lector = new FlatFileItemReaderBuilder<Object>()
                .saveState(false).resource(new FileSystemResource(archivo)).encoding("UTF-8").linesToSkip(1).comments()
                .lineMapper((texto, renglon) -> Archivo.esTotal(texto) ? texto : Pago.leer(texto, renglon)).build();
        ItemWriter<Pago> escritor = pagos -> {
            List<Object[]> filas = pagos.getItems().stream()
                    .map(p -> new Object[] {Date.valueOf(fecha), p.renglon(), p.folio(), p.origen(), p.destino(), p.centavos()}).toList();
            db.batchUpdate("INSERT INTO pagos (fecha, renglon, folio, origen, destino, centavos) VALUES (?, ?, ?, ?, ?, ?)", filas);
        };
        return new StepBuilder("cargar", notas).<Object, Pago>chunk(CARGA).transactionManager(tx)
                .reader(lector).processor(x -> x instanceof Pago p && p.renglon() > cargados ? p : null).writer(escritor).build();
    }

    /** Cada vuelta es un lote y una transacción. */
    private Step aplicar(LocalDate fecha, int lote) {
        return new StepBuilder("aplicar", notas).tasklet((paso, contexto) -> {
            int vistos = db.execute("{? = call cierre.aplicar_lote(?, ?)}", (java.sql.CallableStatement c) -> {
                c.registerOutParameter(1, Types.INTEGER);
                c.setDate(2, Date.valueOf(fecha));
                c.setInt(3, lote);
                c.execute();
                return c.getInt(1);
            });
            paso.incrementWriteCount(vistos);
            return RepeatStatus.continueIf(vistos == lote);
        }, tx).build();
    }

    private Step cuadrar(LocalDate fecha) {
        return new StepBuilder("cuadrar", notas).tasklet((paso, contexto) -> {
            db.update("CALL cierre.cuadrar(?)", Date.valueOf(fecha));
            return RepeatStatus.FINISHED;
        }, tx).build();
    }

    private Step reportar(LocalDate fecha, Path salida) {
        return new StepBuilder("reportar", notas).tasklet((paso, contexto) -> {
            new Reporte(db).escribir(fecha, salida);
            return RepeatStatus.FINISHED;
        }, tx).build();
    }

    /** Los errores -200xx los pone el paquete `cierre`: son decisiones, no fallas. */
    private static Exception causa(JobExecution vuelta) {
        List<Throwable> todas = vuelta.getAllFailureExceptions();
        for (Throwable t : todas) {
            for (Throwable c = t; c != null; c = c.getCause()) {
                if (c instanceof Negativa n) return n;
                if (c instanceof SQLException s && s.getErrorCode() >= 20000 && s.getErrorCode() < 20100)
                    return new Negativa(s.getMessage().lines().findFirst().orElse("").replaceFirst("^ORA-\\d+: ", ""));
            }
        }
        return new IllegalStateException("El cierre se interrumpió. Vuelve a correrlo: seguirá donde se quedó.", todas.isEmpty() ? null : todas.getFirst());
    }
}
