package pe.edu.pucp.paqrap.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import pe.edu.pucp.paqrap.experimentacion.LocalizadorArchivosDatos;
import pe.edu.pucp.paqrap.experimentacion.ServicioArchivosDatos;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * Archivos del cliente: cualquier usuario consulta cuáles hay; solo un
 * administrador sube nuevos archivos de ventas, bloqueos o mantenimiento
 * preventivo, o elimina los que subió (la ruta /api/admin/** exige ADMIN).
 */
@RestController
public class ArchivosDatosController {

    private final ServicioArchivosDatos servicio;

    public ArchivosDatosController(ServicioArchivosDatos servicio) {
        this.servicio = servicio;
    }

    @GetMapping("/api/experimentacion/archivos")
    public List<LocalizadorArchivosDatos.ArchivoDatos> listar() {
        return servicio.listar();
    }

    @PostMapping(value = "/api/admin/datos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ServicioArchivosDatos.ResultadoSubida subir(@RequestParam("archivo") MultipartFile archivo,
                                                       @RequestParam(value = "tipo", required = false) String tipo) {
        if (archivo.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El archivo está vacío");
        }
        ServicioArchivosDatos.TipoArchivo tipoIndicado = null;
        if (tipo != null && !tipo.isBlank()) {
            try {
                tipoIndicado = ServicioArchivosDatos.TipoArchivo.valueOf(tipo.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Tipo de archivo desconocido: use VENTAS, BLOQUEOS o MANTENIMIENTO");
            }
        }
        try (InputStream contenido = archivo.getInputStream()) {
            return servicio.subir(tipoIndicado, archivo.getOriginalFilename(), contenido);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No se pudo leer el archivo enviado");
        }
    }

    @DeleteMapping("/api/admin/datos/{nombre:.+}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable String nombre) {
        servicio.eliminar(nombre);
    }
}
