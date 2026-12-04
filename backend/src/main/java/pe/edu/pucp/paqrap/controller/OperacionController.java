package pe.edu.pucp.paqrap.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import pe.edu.pucp.paqrap.dto.OperacionResponse;
import pe.edu.pucp.paqrap.experimentacion.OperacionDiaADia;
import pe.edu.pucp.paqrap.experimentacion.ServicioArchivosDatos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.YearMonth;

/**
 * Operacion dia a dia compartida (RF-44): el registro de pedidos en linea
 * que hacen los empleados y el plan vigente que se muestra en el mapa.
 * Delega toda la logica en {@link OperacionDiaADia} (STD 4.3).
 */
@RestController
public class OperacionController {

    private final OperacionDiaADia operacion;
    private final ServicioArchivosDatos servicioArchivos;

    public OperacionController(OperacionDiaADia operacion, ServicioArchivosDatos servicioArchivos) {
        this.operacion = operacion;
        this.servicioArchivos = servicioArchivos;
    }

    /** Pedido que un empleado registra a mano; la hora la pone el servidor. */
    public record RegistrarPedidoEnLinea(
            @NotBlank String clienteId,
            @NotNull @Min(0) @Max(70) Integer posX,
            @NotNull @Min(0) @Max(50) Integer posY,
            @NotNull @Min(1) @Max(OperacionDiaADia.CANTIDAD_MAXIMA_REGISTRO) Integer cantidadProducto,
            @NotNull Integer plazoHoras) {
    }

    /** Linea de bloqueo con el formato del archivo del cliente, para un mes dado. */
    public record RegistrarBloqueo(@NotBlank String linea, Integer anio, Integer mes) {
    }

    /**
     * Estado de la operacion. Con {@code version} igual a la vigente responde
     * 204 sin cuerpo: el visualizador consulta seguido sin descargar el plan.
     */
    @GetMapping("/api/operacion")
    public ResponseEntity<OperacionResponse> estado(@RequestParam(name = "version", required = false) Long version) {
        OperacionResponse respuesta = operacion.estado(version);
        return respuesta == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(respuesta);
    }

    @GetMapping("/api/operacion/pedidos")
    public OperacionResponse pedidos() {
        return operacion.pedidos();
    }

    @PostMapping("/api/operacion/pedidos")
    public ResponseEntity<OperacionResponse.PedidoOperacionDto> registrar(
            @Valid @RequestBody RegistrarPedidoEnLinea pedido, Principal usuario) {
        return ResponseEntity.status(HttpStatus.CREATED).body(operacion.registrar(
                pedido.clienteId(), pedido.posX(), pedido.posY(), pedido.cantidadProducto(), pedido.plazoHoras(),
                nombre(usuario)));
    }

    /** Varios pedidos en un archivo de texto (formato de ventas); todos con la hora actual. */
    @PostMapping("/api/operacion/pedidos/archivo")
    public ResponseEntity<OperacionResponse.ResultadoCargaPedidos> registrarArchivo(
            @RequestParam("archivo") MultipartFile archivo, Principal usuario) {
        if (archivo == null || archivo.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Seleccione un archivo de texto con pedidos");
        }
        try {
            String contenido = new String(archivo.getBytes(), StandardCharsets.UTF_8);
            return ResponseEntity.status(HttpStatus.CREATED).body(operacion.registrarArchivo(contenido, nombre(usuario)));
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No se pudo leer el archivo");
        }
    }

    /** Replanifica ya; opcionalmente cambia el algoritmo (IACO o AGAESTW). */
    @PostMapping("/api/operacion/replanificar")
    public OperacionResponse replanificar(@RequestParam(name = "algoritmo", required = false) String algoritmo) {
        return operacion.replanificarAhora(algoritmo);
    }

    /**
     * Agrega un bloqueo al archivo de bloqueos del mes (lo crea si no existe)
     * y replanifica. Si no se indica el mes, se usa el de la operacion.
     */
    @PostMapping("/api/operacion/bloqueos")
    public ResponseEntity<ServicioArchivosDatos.ResultadoSubida> registrarBloqueo(
            @Valid @RequestBody RegistrarBloqueo bloqueo) {
        YearMonth mes = bloqueo.anio() != null && bloqueo.mes() != null
                ? YearMonth.of(bloqueo.anio(), bloqueo.mes())
                : YearMonth.now(OperacionDiaADia.ZONA_OPERACION);
        ServicioArchivosDatos.ResultadoSubida resultado = servicioArchivos.agregarBloqueo(mes, bloqueo.linea());
        operacion.notificarCambioDeBloqueos();
        return ResponseEntity.status(HttpStatus.CREATED).body(resultado);
    }

    /** Deja la operacion limpia (sin pedidos ni rutas). Solo un administrador. */
    @DeleteMapping("/api/admin/operacion")
    public OperacionResponse reiniciar() {
        return operacion.reiniciar();
    }

    /**
     * Demostracion grabada: la operacion se limpia y su reloj avanza
     * {@code aceleracion} veces mas rapido hasta que se termina. Solo un administrador.
     */
    @PostMapping("/api/admin/operacion/demostracion")
    public OperacionResponse iniciarDemostracion(@RequestParam(defaultValue = "60") int aceleracion) {
        return operacion.iniciarDemostracion(aceleracion);
    }

    /** Termina la demostracion: vuelve la hora real y la operacion queda limpia. */
    @DeleteMapping("/api/admin/operacion/demostracion")
    public OperacionResponse terminarDemostracion() {
        return operacion.terminarDemostracion();
    }

    private static String nombre(Principal usuario) {
        return usuario != null ? usuario.getName() : "anonimo";
    }
}
