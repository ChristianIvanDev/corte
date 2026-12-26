package corte;

/** El cierre no se puede hacer y volver a intentarlo no lo arregla: alguien tiene que revisar. */
class Negativa extends RuntimeException {
    Negativa(String mensaje) {
        super(mensaje);
    }
}
