package corte;

import java.util.regex.Pattern;

/** Un renglón del archivo: folio, cuenta de origen, cuenta de destino y centavos. */
record Pago(int renglon, String folio, int origen, int destino, long centavos) {
    static final String ENCABEZADO = "folio,origen,destino,centavos";
    private static final Pattern FORMA = Pattern.compile("([A-Z0-9-]{1,20}),([1-9][0-9]{0,8}),([1-9][0-9]{0,8}),([1-9][0-9]{0,14})");

    /** Lee un pago o explica qué tiene mal el renglón. */
    static Pago leer(String texto, int renglon) {
        var m = FORMA.matcher(texto);
        if (!m.matches()) throw new IllegalArgumentException("Renglón " + renglon + ": se esperaba " + ENCABEZADO + ".");
        return new Pago(renglon, m.group(1), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Long.parseLong(m.group(4)));
    }
}
