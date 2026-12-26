package corte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ArchivoTest {
    @TempDir Path carpeta;

    private Path archivo(String texto) throws Exception {
        return Files.write(carpeta.resolve("pagos.csv"), texto.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void leeUnPago() {
        assertThat(Pago.leer("F-1,10,20,2550", 7)).isEqualTo(new Pago(7, "F-1", 10, 20, 2550));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "F-1,10,20", "F-1,10,20,0", "F-1,10,20,-5", "F-1,10,20,25.50", "F-1,0,20,5", "f1,10,20,5", "F 1,10,20,5", "F-1,10,20,5,", " F-1,10,20,5",
            "F-1,10,20,1234567890123456", "F-1,1234567890,20,5", "=SUMA(A1),10,20,5"})
    void rechazaUnRenglonMalEscrito(String texto) {
        assertThatThrownBy(() -> Pago.leer(texto, 3)).hasMessageContaining("Renglón 3");
    }

    @Test
    void aceptaUnArchivoCompletoYSuHuellaNoDependeDeWindows() throws Exception {
        String texto = "folio,origen,destino,centavos\nF-1,1,2,100\nF-2,2,1,50\nTOTAL,2,150\n";
        var resumen = Archivo.revisar(archivo(texto));
        String huella = resumen.huella();
        assertThat(resumen).isEqualTo(new Archivo.Resumen(huella, 2, 150));
        assertThat(huella).hasSize(64).isEqualTo(Archivo.revisar(archivo(texto.replace("\n", "\r\n"))).huella());
        assertThat(huella).isNotEqualTo(Archivo.revisar(archivo(texto.replace("F-2", "F-3"))).huella());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "F-1,1,2,100;TOTAL,1,100               | encabezado",
            "folio,origen,destino,centavos;F-1,1,2,100 | incompleto",
            "folio,origen,destino,centavos;F-1,1,2,100;TOTAL,2,100 | pero hay 1 y 100",
            "folio,origen,destino,centavos;F-1,1,2,100;TOTAL,1,101 | pero hay 1 y 100",
            "folio,origen,destino,centavos;TOTAL,1,100;F-1,1,2,100 | después del total",
            "folio,origen,destino,centavos;F-1,1,2;TOTAL,0,0 | Renglón 2"})
    void noPagaUnArchivoSospechoso(String texto, String motivo) {
        assertThatThrownBy(() -> Archivo.revisar(archivo(texto.replace(';', '\n')))).isInstanceOf(Negativa.class).hasMessageContaining(motivo);
    }

    @Test
    void explicaOtrosProblemas() throws Exception {
        assertThatThrownBy(() -> Archivo.revisar(carpeta.resolve("no-esta.csv"))).isInstanceOf(Negativa.class).hasMessageContaining("No existe");
        Path latin = Files.write(carpeta.resolve("latin.csv"), "folio,ñ\n".getBytes(StandardCharsets.ISO_8859_1));
        assertThatThrownBy(() -> Archivo.revisar(latin)).isInstanceOf(Negativa.class).hasMessageContaining("UTF-8");
        assertThatThrownBy(() -> Archivo.revisar(archivo(Pago.ENCABEZADO + "\n" + "x\n".repeat(15) + "TOTAL,0,0\n"))).hasMessageContaining("Y 5 errores más");
    }
}
