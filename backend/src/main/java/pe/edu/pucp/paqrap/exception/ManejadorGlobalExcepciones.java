package pe.edu.pucp.paqrap.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Traduce las excepciones del dominio a respuestas HTTP. Los controladores
 * no deben construir respuestas de error por su cuenta (STD 4.8.1).
 */
@RestControllerAdvice
public class ManejadorGlobalExcepciones {

    private static final Logger log = LoggerFactory.getLogger(ManejadorGlobalExcepciones.class);

    @ExceptionHandler(PedidoInvalidoException.class)
    public ResponseEntity<Object> manejarPedidoInvalido(PedidoInvalidoException ex) {
        log.warn("Pedido invalido: {}", ex.getMessage());
        return construirRespuesta(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(StockInsuficienteException.class)
    public ResponseEntity<Object> manejarStockInsuficiente(StockInsuficienteException ex) {
        log.warn("Stock insuficiente: {}", ex.getMessage());
        return construirRespuesta(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(PlazoIncumplibleException.class)
    public ResponseEntity<Object> manejarPlazoIncumplible(PlazoIncumplibleException ex) {
        log.warn("Plazo incumplible: {}", ex.getMessage());
        return construirRespuesta(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(CargaArchivoException.class)
    public ResponseEntity<Object> manejarCargaArchivo(CargaArchivoException ex) {
        log.error("Error al cargar archivo de datos: {}", ex.getMessage(), ex);
        return construirRespuesta(HttpStatus.UNPROCESSABLE_ENTITY, ex.getMessage());
    }

    @ExceptionHandler(ParametrosInvalidosException.class)
    public ResponseEntity<Object> manejarParametrosInvalidos(ParametrosInvalidosException ex) {
        log.warn("Parametros invalidos: {}", ex.getMessage());
        return construirRespuesta(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    /**
     * Campos obligatorios vacios o fuera de rango en el cuerpo de la peticion
     * (RF-64): se informa cada campo para que el visualizador lo muestre.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Object> manejarValidacion(MethodArgumentNotValidException ex) {
        String detalle = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .distinct()
                .collect(Collectors.joining("; "));
        log.warn("Peticion rechazada por validacion: {}", detalle);
        return construirRespuesta(HttpStatus.BAD_REQUEST,
                detalle.isBlank() ? "La peticion tiene campos invalidos" : "Campos invalidos: " + detalle);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Object> manejarArgumentoInvalido(IllegalArgumentException ex) {
        log.warn("Argumento invalido: {}", ex.getMessage());
        return construirRespuesta(HttpStatus.BAD_REQUEST,
                ex.getMessage() != null ? ex.getMessage() : "Argumento invalido");
    }

    /**
     * Errores con estado explicito (409 usuario repetido, 400 contrasena
     * debil, 401 sin sesion...): el motivo llega al usuario en vez de un
     * cuerpo vacio. Se repite en "message", la clave que lee el login.
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Object> manejarArchivoGrande(MaxUploadSizeExceededException ex) {
        return construirRespuesta(HttpStatus.PAYLOAD_TOO_LARGE, "El archivo supera el máximo permitido de 25 MB");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Object> manejarEstado(ResponseStatusException ex) {
        HttpStatus estado = HttpStatus.resolve(ex.getStatusCode().value());
        String mensaje = ex.getReason() != null ? ex.getReason()
                : estado != null ? estado.getReasonPhrase() : "Error";
        Map<String, Object> cuerpo = Map.of(
                "instante", LocalDateTime.now().toString(),
                "estado", ex.getStatusCode().value(),
                "mensaje", mensaje,
                "message", mensaje);
        return ResponseEntity.status(ex.getStatusCode()).body(cuerpo);
    }

    private ResponseEntity<Object> construirRespuesta(HttpStatus estado, String mensaje) {
        Map<String, Object> cuerpo = Map.of(
                "instante", LocalDateTime.now().toString(),
                "estado", estado.value(),
                "mensaje", mensaje,
                "message", mensaje);
        return ResponseEntity.status(estado).body(cuerpo);
    }
}
