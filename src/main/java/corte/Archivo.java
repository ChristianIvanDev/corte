package corte;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.MalformedInputException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/** El archivo de pagos del día. Termina con «TOTAL,pagos,centavos». */
final class Archivo {
    private static final Pattern TOTAL = Pattern.compile("TOTAL,([0-9]{1,9}),([0-9]{1,18})");
    private static final int ERRORES_A_MOSTRAR = 10;

    record Resumen(String huella, int pagos, long centavos) {}

    private Archivo() {}

    static boolean esTotal(String texto) {
        return texto.startsWith("TOTAL,");
    }

    /** Lo lee completo antes de mover dinero. Si algo no se entiende o no suma, no se paga nada. */
    static Resumen revisar(Path ruta) {
        List<String> errores = new ArrayList<>();
        MessageDigest huella = sha256();
        long suma = 0;
        int pagos = 0;
        String total = null;
        try (var lector = Files.newBufferedReader(ruta)) {
            String texto;
            for (int renglon = 1; (texto = lector.readLine()) != null; renglon++) {
                huella.update((texto + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (renglon == 1) {
                    if (!texto.equals(Pago.ENCABEZADO)) errores.add("Renglón 1: el encabezado debe ser " + Pago.ENCABEZADO + ".");
                } else if (total != null) {
                    errores.add("Renglón " + renglon + ": hay algo después del total.");
                } else if (esTotal(texto)) {
                    total = texto;
                } else {
                    try {
                        suma = Math.addExact(suma, Pago.leer(texto, renglon).centavos());
                        pagos++;
                    } catch (IllegalArgumentException e) {
                        errores.add(e.getMessage());
                    }
                }
            }
        } catch (NoSuchFileException e) {
            throw new Negativa("No existe el archivo " + ruta + ".");
        } catch (MalformedInputException e) {
            throw new Negativa("El archivo no está en UTF-8.");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (errores.isEmpty()) {
            var m = TOTAL.matcher(total == null ? "" : total);
            if (!m.matches()) errores.add("Falta el total al final: puede estar incompleto.");
            else if (Integer.parseInt(m.group(1)) != pagos || Long.parseLong(m.group(2)) != suma)
                errores.add("El total dice " + m.group(1) + " pagos y " + m.group(2) + " centavos, pero hay " + pagos + " y " + suma + ".");
        }
        if (!errores.isEmpty()) {
            int mas = errores.size() - ERRORES_A_MOSTRAR;
            throw new Negativa("El archivo no se puede pagar.\n  " + String.join("\n  ", errores.subList(0, Math.min(errores.size(), ERRORES_A_MOSTRAR)))
                    + (mas > 0 ? "\n  Y " + mas + " errores más." : ""));
        }
        return new Resumen(HexFormat.of().formatHex(huella.digest()), pagos, suma);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
