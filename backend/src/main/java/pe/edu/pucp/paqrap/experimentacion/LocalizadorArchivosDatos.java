package pe.edu.pucp.paqrap.experimentacion;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import pe.edu.pucp.paqrap.exception.CargaArchivoException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Localiza los archivos del cliente y los entrega como rutas del sistema de
 * archivos, que es lo que esperan los lectores de {@code carga} (STD 4.7).
 *
 * <p>Origenes, de mayor a menor prioridad:</p>
 * <ol>
 *   <li>Los archivos que un administrador sube desde el visualizador,
 *       guardados en {@code paqrap.datos.directorio-subidos}.</li>
 *   <li>Una carpeta adicional de solo lectura,
 *       {@code paqrap.datos.directorio-adicional}, que solo usa el perfil
 *       {@code local} (desarrollo y pruebas) para tener a mano los datos del
 *       cliente que viven en {@code datos-cliente/}.</li>
 *   <li>Los incluidos en {@code resources/datos}: solo el plan de
 *       mantenimiento. La solucion entregada no trae ventas ni bloqueos
 *       (indicaciones del curso): se suben en el sistema desplegado.</li>
 * </ol>
 *
 * <p>Cuando la aplicacion corre empaquetada en un jar el recurso no es un
 * fichero, asi que se copia a una carpeta temporal conservando su nombre:
 * los lectores validan el nombre del archivo antes de leerlo, de modo que
 * renombrarlo lo invalidaria.</p>
 */
@Component
public class LocalizadorArchivosDatos {

    private static final String PATRON_RECURSOS = "classpath*:datos/*.txt";

    /** Un archivo de datos disponible y su origen. */
    public record ArchivoDatos(String nombre, boolean subido, long tamanoBytes, Instant modificado) {
    }

    private final PathMatchingResourcePatternResolver resolvedor = new PathMatchingResourcePatternResolver();
    private final Path directorioSubidos;
    private final Path directorioAdicional;
    private Path carpetaTemporal;

    public LocalizadorArchivosDatos(
            @Value("${paqrap.datos.directorio-subidos:datos-subidos}") String directorioSubidos,
            @Value("${paqrap.datos.directorio-adicional:}") String directorioAdicional) {
        this.directorioSubidos = Path.of(directorioSubidos).toAbsolutePath().normalize();
        this.directorioAdicional = directorioAdicional == null || directorioAdicional.isBlank()
                ? null
                : Path.of(directorioAdicional).toAbsolutePath().normalize();
    }

    public Path getDirectorioSubidos() {
        return directorioSubidos;
    }

    /** Nombres de los archivos disponibles (incluidos y subidos), en orden alfabetico. */
    public List<String> listarNombres() {
        TreeSet<String> nombres = new TreeSet<>(nombresIncluidos());
        nombres.addAll(nombresEn(directorioAdicional));
        nombres.addAll(nombresSubidos());
        return new ArrayList<>(nombres);
    }

    /** Detalle de cada archivo disponible, para la pantalla de datos del cliente. */
    public List<ArchivoDatos> listarArchivos() {
        List<String> subidos = nombresSubidos();
        List<ArchivoDatos> archivos = new ArrayList<>();
        for (String nombre : listarNombres()) {
            if (subidos.contains(nombre)) {
                Path ruta = directorioSubidos.resolve(nombre);
                try {
                    archivos.add(new ArchivoDatos(nombre, true, Files.size(ruta),
                            Files.getLastModifiedTime(ruta).toInstant()));
                } catch (IOException e) {
                    archivos.add(new ArchivoDatos(nombre, true, 0, null));
                }
            } else if (enAdicional(nombre)) {
                Path ruta = directorioAdicional.resolve(nombre);
                long tamano = 0;
                try {
                    tamano = Files.size(ruta);
                } catch (IOException ignorado) {
                    // El tamano es informativo.
                }
                archivos.add(new ArchivoDatos(nombre, false, tamano, null));
            } else {
                long tamano = 0;
                try {
                    tamano = resolvedor.getResource("classpath:datos/" + nombre).contentLength();
                } catch (IOException ignorado) {
                    // El tamano es informativo.
                }
                archivos.add(new ArchivoDatos(nombre, false, tamano, null));
            }
        }
        archivos.sort(Comparator.comparing(ArchivoDatos::nombre));
        return archivos;
    }

    public boolean existe(String nombreArchivo) {
        return esSubido(nombreArchivo) || enAdicional(nombreArchivo)
                || resolvedor.getResource("classpath:datos/" + nombreArchivo).exists();
    }

    private boolean enAdicional(String nombreArchivo) {
        if (directorioAdicional == null) {
            return false;
        }
        Path ruta = directorioAdicional.resolve(nombreArchivo).normalize();
        return ruta.startsWith(directorioAdicional) && Files.isRegularFile(ruta);
    }

    public boolean esSubido(String nombreArchivo) {
        return Files.isRegularFile(directorioSubidos.resolve(nombreArchivo).normalize());
    }

    public Path localizar(String nombreArchivo) {
        Path subido = directorioSubidos.resolve(nombreArchivo).normalize();
        if (subido.startsWith(directorioSubidos) && Files.isRegularFile(subido)) {
            return subido;
        }
        if (enAdicional(nombreArchivo)) {
            return directorioAdicional.resolve(nombreArchivo).normalize();
        }
        Resource recurso = resolvedor.getResource("classpath:datos/" + nombreArchivo);
        if (!recurso.exists()) {
            throw new CargaArchivoException("No se encontro el archivo de datos: " + nombreArchivo);
        }
        try {
            return recurso.getFile().toPath();
        } catch (IOException noEsUnFichero) {
            return copiarATemporal(recurso, nombreArchivo);
        }
    }

    private List<String> nombresIncluidos() {
        try {
            return Arrays.stream(resolvedor.getResources(PATRON_RECURSOS))
                    .map(Resource::getFilename)
                    .filter(nombre -> nombre != null && !nombre.isBlank())
                    .toList();
        } catch (IOException e) {
            throw new CargaArchivoException("No se pudo listar la carpeta de datos", e);
        }
    }

    private List<String> nombresSubidos() {
        return nombresEn(directorioSubidos);
    }

    private static List<String> nombresEn(Path directorio) {
        if (directorio == null || !Files.isDirectory(directorio)) {
            return List.of();
        }
        try (Stream<Path> archivos = Files.list(directorio)) {
            return archivos.filter(Files::isRegularFile)
                    .map(ruta -> ruta.getFileName().toString())
                    .filter(nombre -> nombre.endsWith(".txt"))
                    .toList();
        } catch (IOException e) {
            throw new CargaArchivoException("No se pudo listar la carpeta de archivos subidos", e);
        }
    }

    private Path copiarATemporal(Resource recurso, String nombreArchivo) {
        try {
            if (carpetaTemporal == null) {
                carpetaTemporal = Files.createTempDirectory("paqrap-datos");
                carpetaTemporal.toFile().deleteOnExit();
            }
            Path destino = carpetaTemporal.resolve(nombreArchivo);
            if (!Files.exists(destino)) {
                try (InputStream entrada = recurso.getInputStream()) {
                    Files.copy(entrada, destino);
                }
                destino.toFile().deleteOnExit();
            }
            return destino;
        } catch (IOException e) {
            throw new CargaArchivoException("No se pudo preparar el archivo de datos: " + nombreArchivo, e);
        }
    }
}
