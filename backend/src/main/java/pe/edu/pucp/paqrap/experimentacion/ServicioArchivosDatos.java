package pe.edu.pucp.paqrap.experimentacion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import pe.edu.pucp.paqrap.carga.LectorBloqueos;
import pe.edu.pucp.paqrap.carga.LectorMantenimiento;
import pe.edu.pucp.paqrap.carga.LectorVentas;
import pe.edu.pucp.paqrap.carga.ResultadoCarga;
import pe.edu.pucp.paqrap.exception.CargaArchivoException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Carga de nuevos archivos del cliente desde el visualizador: ventas,
 * bloqueos y planes de mantenimiento preventivo.
 *
 * <p>Antes de guardarlo, el archivo se lee con el mismo lector que usa el
 * planificador: si el nombre no sigue la convencion del cliente o ninguna
 * linea tiene el formato esperado, se rechaza y no reemplaza nada. Los
 * archivos validos quedan disponibles al instante en la Consola, sin volver
 * a desplegar.</p>
 */
@Service
public class ServicioArchivosDatos {

    private static final Logger log = LoggerFactory.getLogger(ServicioArchivosDatos.class);
    private static final int MAXIMO_RECHAZOS_REPORTADOS = 10;

    public enum TipoArchivo {
        VENTAS(Pattern.compile("ventas\\.\\d{6}\\.txt"), "ventas.aaaamm.txt (p. ej. ventas.202901.txt)"),
        BLOQUEOS(Pattern.compile("bloqueo\\.\\d{4}\\.txt"), "bloqueo.aamm.txt (p. ej. bloqueo.2901.txt)"),
        MANTENIMIENTO(Pattern.compile("mant\\.preventivo\\.\\d{2}\\.\\d{2}\\.txt"),
                "mant.preventivo.mm.mm.txt (p. ej. mant.preventivo.01.02.txt)");

        private final Pattern patron;
        private final String convencion;

        TipoArchivo(Pattern patron, String convencion) {
            this.patron = patron;
            this.convencion = convencion;
        }

        public static TipoArchivo desdeNombre(String nombre) {
            for (TipoArchivo tipo : values()) {
                if (tipo.patron.matcher(nombre).matches()) {
                    return tipo;
                }
            }
            return null;
        }
    }

    /** Lo que se reporta al visualizador tras subir un archivo. */
    public record ResultadoSubida(
            String nombre,
            TipoArchivo tipo,
            boolean reemplazaAnterior,
            int registrosLeidos,
            int registrosAceptados,
            int registrosRechazados,
            List<String> detalleRechazos) {
    }

    private final LocalizadorArchivosDatos localizador;
    private final LectorVentas lectorVentas;
    private final LectorBloqueos lectorBloqueos;
    private final LectorMantenimiento lectorMantenimiento;

    public ServicioArchivosDatos(LocalizadorArchivosDatos localizador,
                                 LectorVentas lectorVentas,
                                 LectorBloqueos lectorBloqueos,
                                 LectorMantenimiento lectorMantenimiento) {
        this.localizador = localizador;
        this.lectorVentas = lectorVentas;
        this.lectorBloqueos = lectorBloqueos;
        this.lectorMantenimiento = lectorMantenimiento;
    }

    public List<LocalizadorArchivosDatos.ArchivoDatos> listar() {
        return localizador.listarArchivos();
    }

    /**
     * Valida y guarda un archivo. El tipo indicado debe coincidir con la
     * convencion del nombre, para que un archivo no termine leido como otro.
     */
    public ResultadoSubida subir(TipoArchivo tipoIndicado, String nombreOriginal, InputStream contenido) {
        String nombre = nombreOriginal == null ? "" : Path.of(nombreOriginal).getFileName().toString().trim();
        nombre = nombre.toLowerCase(Locale.ROOT);
        TipoArchivo tipo = TipoArchivo.desdeNombre(nombre);
        if (tipo == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El nombre «" + nombreOriginal + "» no sigue la convención del cliente. Use "
                            + (tipoIndicado != null ? tipoIndicado.convencion : "ventas.aaaamm.txt, bloqueo.aamm.txt o mant.preventivo.mm.mm.txt")
                            + ".");
        }
        if (tipoIndicado != null && tipoIndicado != tipo) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El archivo «" + nombre + "» es de " + tipo.name().toLowerCase(Locale.ROOT)
                            + ", no de " + tipoIndicado.name().toLowerCase(Locale.ROOT) + ".");
        }

        Path carpetaTemporal = null;
        try {
            // Se valida en una carpeta temporal con el nombre final: los lectores revisan el nombre.
            carpetaTemporal = Files.createTempDirectory("paqrap-subida");
            Path temporal = carpetaTemporal.resolve(nombre);
            Files.copy(contenido, temporal, StandardCopyOption.REPLACE_EXISTING);
            ResultadoCarga resumen = leer(tipo, temporal);
            if (resumen.getRegistrosAceptados() == 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Ninguna línea de «" + nombre + "» tiene el formato esperado"
                                + (resumen.getDetalleRechazos().isEmpty() ? "." : ": " + resumen.getDetalleRechazos().get(0)));
            }

            Files.createDirectories(localizador.getDirectorioSubidos());
            Path destino = localizador.getDirectorioSubidos().resolve(nombre).normalize();
            if (!destino.startsWith(localizador.getDirectorioSubidos())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nombre de archivo no permitido");
            }
            boolean reemplaza = localizador.existe(nombre);
            Files.move(temporal, destino, StandardCopyOption.REPLACE_EXISTING);
            log.info("Archivo de datos subido: {} ({} aceptados, {} rechazados){}", nombre,
                    resumen.getRegistrosAceptados(), resumen.getRegistrosRechazados(), reemplaza ? " - reemplaza al anterior" : "");
            return new ResultadoSubida(nombre, tipo, reemplaza, resumen.getRegistrosLeidos(),
                    resumen.getRegistrosAceptados(), resumen.getRegistrosRechazados(),
                    resumen.getDetalleRechazos().stream().limit(MAXIMO_RECHAZOS_REPORTADOS).toList());
        } catch (IOException e) {
            throw new CargaArchivoException("No se pudo guardar el archivo " + nombre, e);
        } finally {
            borrarCarpeta(carpetaTemporal);
        }
    }

    /**
     * Agrega una linea al archivo de bloqueos del mes ({@code bloqueo.aamm.txt}),
     * creandolo si no existe. La linea se valida sola antes de tocar el archivo.
     */
    public synchronized ResultadoSubida agregarBloqueo(YearMonth mes, String linea) {
        String limpia = linea == null ? "" : linea.strip();
        String nombre = String.format("bloqueo.%02d%02d.txt", mes.getYear() % 100, mes.getMonthValue());
        Path carpetaTemporal = null;
        try {
            carpetaTemporal = Files.createTempDirectory("paqrap-bloqueo");
            Path soloLinea = carpetaTemporal.resolve(nombre);
            Files.writeString(soloLinea, limpia + System.lineSeparator());
            ResultadoCarga resumen = lectorBloqueos.leer(soloLinea).resumen();
            if (resumen.getRegistrosAceptados() != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El bloqueo debe tener el formato ##d##h##m-##d##h##m:x1,y1,x2,y2,… "
                                + (resumen.getDetalleRechazos().isEmpty() ? "" : "(" + resumen.getDetalleRechazos().get(0) + ")"));
            }
            String anterior = localizador.existe(nombre) ? Files.readString(localizador.localizar(nombre)) : "";
            StringBuilder contenido = new StringBuilder(anterior);
            // Si otro operador ya registro el mismo bloqueo, no se duplica en el archivo.
            boolean yaRegistrado = anterior.lines().map(String::strip).anyMatch(limpia::equals);
            if (!yaRegistrado) {
                if (!anterior.isEmpty() && !anterior.endsWith("\n")) {
                    contenido.append(System.lineSeparator());
                }
                contenido.append(limpia).append(System.lineSeparator());
            }
            return subir(TipoArchivo.BLOQUEOS, nombre,
                    new ByteArrayInputStream(contenido.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw new CargaArchivoException("No se pudo registrar el bloqueo en " + nombre, e);
        } finally {
            borrarCarpeta(carpetaTemporal);
        }
    }

    /** Elimina un archivo subido; los archivos incluidos con la aplicación no se pueden borrar. */
    public void eliminar(String nombre) {
        if (TipoArchivo.desdeNombre(nombre) == null || !localizador.esSubido(nombre)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Solo se pueden eliminar archivos subidos desde el visualizador");
        }
        try {
            Files.deleteIfExists(localizador.getDirectorioSubidos().resolve(nombre).normalize());
            log.info("Archivo de datos subido eliminado: {}", nombre);
        } catch (IOException e) {
            throw new CargaArchivoException("No se pudo eliminar el archivo " + nombre, e);
        }
    }

    private ResultadoCarga leer(TipoArchivo tipo, Path archivo) {
        return switch (tipo) {
            case VENTAS -> lectorVentas.leer(archivo).resumen();
            case BLOQUEOS -> lectorBloqueos.leer(archivo).resumen();
            case MANTENIMIENTO -> lectorMantenimiento.leer(archivo).resumen();
        };
    }

    private static void borrarCarpeta(Path carpeta) {
        if (carpeta == null) {
            return;
        }
        try (Stream<Path> contenido = Files.walk(carpeta)) {
            contenido.sorted((a, b) -> b.getNameCount() - a.getNameCount()).forEach(ruta -> {
                try {
                    Files.deleteIfExists(ruta);
                } catch (IOException ignorado) {
                    // Carpeta temporal: el sistema la limpia si queda algo.
                }
            });
        } catch (IOException ignorado) {
            // Idem.
        }
    }
}
