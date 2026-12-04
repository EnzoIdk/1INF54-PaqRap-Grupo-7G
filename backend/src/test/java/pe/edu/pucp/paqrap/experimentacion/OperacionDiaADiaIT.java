package pe.edu.pucp.paqrap.experimentacion;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;
import pe.edu.pucp.paqrap.config.ParametrosFlota;
import pe.edu.pucp.paqrap.config.ParametrosOperacion;
import pe.edu.pucp.paqrap.dto.ExperimentacionResponse;
import pe.edu.pucp.paqrap.dto.OperacionResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Operacion dia a dia compartida: la prueba de "Software en vivo" con sus
 * dos rondas de registro. Primero 16 pedidos regulares grandes en el noreste;
 * cuando las unidades ya estan en ruta llegan 16 pedidos priorizados (4 h) en
 * el noroeste, y las unidades deben cambiar de destino.
 */
@SpringBootTest
@ActiveProfiles("local")
class OperacionDiaADiaIT {

    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    private OperacionDiaADia operacion;

    @Autowired
    private ServicioArchivosDatos servicioArchivos;

    @Autowired
    private ParametrosOperacion parametrosOperacion;

    private RelojAjustable reloj;

    @BeforeEach
    void preparar() {
        reloj = new RelojAjustable(LocalDateTime.of(2026, 12, 4, 9, 0).atZone(LIMA).toInstant());
        operacion.usarReloj(reloj);
        operacion.reiniciar();
    }

    @AfterEach
    void limpiar() {
        operacion.reiniciar();
        operacion.usarReloj(Clock.system(LIMA));
    }

    @Test
    @DisplayName("Dos rondas: los pedidos de 4 h desvian a unidades que ya estaban en ruta")
    void replanificaPorPrioridad() {
        int[][] primera = {{69, 49}, {68, 49}, {67, 49}, {66, 49}, {65, 49}, {64, 49}, {63, 49}, {62, 49},
                {69, 47}, {68, 47}, {67, 47}, {66, 47}, {65, 47}, {64, 47}, {63, 47}, {62, 47}};
        for (int i = 0; i < primera.length; i++) {
            operacion.registrar("c" + (9999 - i), primera[i][0], primera[i][1], 90, 36, "estudiante" + (i / 4 + 1));
            reloj.avanzar(Duration.ofSeconds(20));
        }
        OperacionResponse tras1 = operacion.replanificarAhora(null);
        ExperimentacionResponse.EjecucionDto plan1 = tras1.corrida().ejecuciones().get(0);
        assertEquals(16, tras1.pedidos().size());
        assertFalse(plan1.rutas().isEmpty(), "la primera ronda se planifica");
        assertTrue(plan1.pedidosSinAtender().isEmpty(), "todo pedido queda programado, aunque sea en un viaje posterior");
        assertTodosCubiertos(tras1);

        // Las unidades salen y recorren mas de 4 km antes de la segunda ronda.
        reloj.avanzar(Duration.ofMinutes(25));
        int minutoSegunda = minutoDe(tras1, reloj.instant());
        long enRutaAntes = plan1.rutas().stream()
                .filter(ruta -> ruta.minutoSalida() <= minutoSegunda && ruta.minutoFin() > minutoSegunda).count();
        assertTrue(enRutaAntes > 0, "hay unidades en ruta al empezar la segunda ronda");

        List<String> urgentes = new java.util.ArrayList<>();
        int[][] segunda = {{1, 49}, {2, 49}, {3, 49}, {4, 49}, {5, 49}, {6, 49}, {7, 49}, {8, 49},
                {1, 47}, {2, 47}, {3, 47}, {4, 47}, {5, 47}, {6, 47}, {7, 47}, {8, 47}};
        String archivo = java.util.Arrays.stream(segunda)
                .map(xy -> String.format("%02dd%02dh%02dm:%02d,%02d,c%d,70,4", 4, 9, 50, xy[0], xy[1], 9000 + xy[0] + xy[1]))
                .collect(Collectors.joining("\n"));
        OperacionResponse.ResultadoCargaPedidos carga = operacion.registrarArchivo(archivo + "\nlinea mala", "estudiante1");
        assertEquals(16, carga.pedidosRegistrados());
        assertEquals(1, carga.rechazos().size());
        urgentes.addAll(carga.codigos());

        OperacionResponse tras2 = operacion.replanificarAhora(null);
        assertEquals(32, tras2.pedidos().size());
        assertTodosCubiertos(tras2);
        assertFalse(tras2.cambiosDestino().isEmpty(), "alguna unidad en ruta cambia de destino");
        assertTrue(tras2.corrida().ejecuciones().get(0).pedidosSinAtender().isEmpty(), "ningun pedido queda sin unidad");

        ExperimentacionResponse.EjecucionDto plan2 = tras2.corrida().ejecuciones().get(0);
        Set<String> desviadas = new HashSet<>();
        tras2.cambiosDestino().forEach(cambio -> desviadas.add(cambio.codigoUnidad()));
        for (String unidad : desviadas) {
            ExperimentacionResponse.RutaDto ruta = plan2.rutas().stream()
                    .filter(candidata -> candidata.codigoUnidad().equals(unidad)
                            && candidata.minutoSalida() <= minutoSegunda
                            && candidata.paradas().stream().anyMatch(parada -> esDe(parada.codigoPedido(), urgentes)))
                    .findFirst().orElseThrow(() -> new AssertionError(unidad + " no lleva pedidos urgentes"));
            assertTrue(ruta.paradas().stream()
                            .filter(parada -> esDe(parada.codigoPedido(), urgentes))
                            .allMatch(ExperimentacionResponse.ParadaDto::cumplePlazo),
                    "el desvio solo se hace si llega a tiempo: " + unidad);
            // El recorrido sigue siendo continuo y fechado de forma creciente.
            for (int i = 1; i < ruta.minutosPorNodo().size(); i++) {
                assertTrue(ruta.minutosPorNodo().get(i) >= ruta.minutosPorNodo().get(i - 1), "minutos crecientes");
            }
        }
        // Las rutas que ya habian salido conservan su salida: no se reescribe el pasado.
        Set<String> salidasAntes = plan1.rutas().stream()
                .filter(ruta -> ruta.minutoSalida() <= minutoSegunda)
                .map(ruta -> ruta.codigoUnidad() + "@" + ruta.minutoSalida())
                .collect(Collectors.toSet());
        Set<String> salidasDespues = plan2.rutas().stream()
                .map(ruta -> ruta.codigoUnidad() + "@" + ruta.minutoSalida())
                .collect(Collectors.toSet());
        assertTrue(salidasDespues.containsAll(salidasAntes), "las rutas en curso se conservan");
    }

    @Test
    @DisplayName("Rechaza pedidos invalidos y responde 204 si el visualizador ya tiene la version")
    void validacionesYVersion() {
        assertThrows(ResponseStatusException.class, () -> operacion.registrar("c1", 71, 10, 5, 36, "x"));
        assertThrows(ResponseStatusException.class, () -> operacion.registrar("c1", 10, 10, 5, 5, "x"));
        assertThrows(ResponseStatusException.class, () -> operacion.registrar("cliente", 10, 10, 5, 36, "x"));
        OperacionResponse estado = operacion.estado(null);
        assertNotNull(estado);
        assertEquals(null, operacion.estado(estado.version()));
        OperacionResponse.PedidoOperacionDto pedido = operacion.registrar("9999", 10, 10, 30, 8, "x");
        assertEquals("c9999", pedido.clienteId());
        assertTrue(pedido.codigo().startsWith("R-"));
    }

    @Test
    @DisplayName("La demostracion acelera el reloj de la operacion y al terminar vuelve la hora real, sin pedidos")
    void demostracionAcelerada() throws InterruptedException {
        assertThrows(ResponseStatusException.class, () -> operacion.iniciarDemostracion(1));
        OperacionResponse inicio = operacion.iniciarDemostracion(60);
        assertEquals(60.0, inicio.aceleracion());
        assertTrue(inicio.pedidos().isEmpty());
        long realAntes = System.currentTimeMillis();
        Thread.sleep(500);
        OperacionResponse despues = operacion.estado(null);
        long avanceSimulado = despues.ahoraEpochMs() - inicio.ahoraEpochMs();
        long avanceReal = System.currentTimeMillis() - realAntes;
        assertTrue(avanceSimulado >= 20 * avanceReal, "el reloj debe correr unas 60 veces mas rapido: " + avanceSimulado);
        operacion.registrar("c1", 10, 10, 5, 36, "demo");

        OperacionResponse fin = operacion.terminarDemostracion();
        assertEquals(1.0, fin.aceleracion());
        assertTrue(fin.pedidos().isEmpty());
        assertTrue(Math.abs(fin.ahoraEpochMs() - System.currentTimeMillis()) < 5_000);
    }

    @Test
    @DisplayName("Al cambiar la capacidad, las partes que aun no salen se dividen de nuevo y se replanifica")
    void cambioDeCapacidadRedivide() {
        ParametrosFlota inicial = parametrosOperacion.flota();
        try {
            // 999 u con autos de 24: 42 partes; los autos llevan la primera ola y el resto queda para despues.
            operacion.registrar("c1", 60, 40, 999, 36, "x");
            OperacionResponse antes = operacion.replanificarAhora(null);
            assertEquals(42, antes.pedidos().get(0).partes());
            int minuto = minutoDe(antes, reloj.instant());
            List<ExperimentacionResponse.ParadaDto> enCamino = antes.corrida().ejecuciones().get(0).rutas().stream()
                    .filter(ruta -> ruta.minutoSalida() <= minuto)
                    .flatMap(ruta -> ruta.paradas().stream())
                    .toList();
            assertFalse(enCamino.isEmpty(), "hay partes que ya salieron");
            int cantidadEnCamino = enCamino.stream().mapToInt(ExperimentacionResponse.ParadaDto::cantidadProducto).sum();

            parametrosOperacion.actualizar(conCapacidadAuto(inicial, 30), parametrosOperacion.almacen());
            operacion.notificarCambioDeParametros();
            OperacionResponse con30 = operacion.replanificarAhora(null);
            int esperadas = enCamino.size() + (999 - cantidadEnCamino + 29) / 30;
            assertEquals(esperadas, con30.pedidos().get(0).partes(), "las partes pendientes se agrupan de a 30");
            assertTodosCubiertos(con30);
            Set<String> codigos = new HashSet<>();
            con30.corrida().ejecuciones().get(0).rutas().stream().flatMap(ruta -> ruta.paradas().stream())
                    .forEach(parada -> assertTrue(codigos.add(parada.codigoPedido()), "codigo repetido " + parada.codigoPedido()));
            // Lo que ya habia salido no cambia.
            Set<String> enCaminoAntes = enCamino.stream().map(ExperimentacionResponse.ParadaDto::codigoPedido)
                    .collect(Collectors.toSet());
            assertTrue(codigos.containsAll(enCaminoAntes), "las partes en camino se conservan");

            parametrosOperacion.actualizar(conCapacidadAuto(inicial, 20), parametrosOperacion.almacen());
            operacion.notificarCambioDeParametros();
            OperacionResponse con20 = operacion.replanificarAhora(null);
            assertTodosCubiertos(con20);
            int minuto20 = minutoDe(con20, reloj.instant());
            assertTrue(con20.corrida().ejecuciones().get(0).rutas().stream()
                            .filter(ruta -> ruta.minutoSalida() > minuto20)
                            .flatMap(ruta -> ruta.paradas().stream())
                            .allMatch(parada -> parada.cantidadProducto() <= 20),
                    "ninguna parte pendiente supera la unidad mas grande");
        } finally {
            parametrosOperacion.restablecer();
        }
    }

    private static ParametrosFlota conCapacidadAuto(ParametrosFlota base, int capacidad) {
        return new ParametrosFlota(base.velocidadKmhAuto(), base.velocidadKmhMoto(), base.velocidadKmhBicicleta(),
                capacidad, base.capacidadMoto(), base.capacidadBicicleta(),
                base.costoKmAuto(), base.costoKmMoto(), base.costoKmBicicleta(),
                base.cantidadAutos(), base.cantidadMotos(), base.cantidadBicicletas());
    }

    @Test
    @DisplayName("Un bloqueo registrado se agrega al archivo del mes")
    void registraBloqueo() {
        java.time.YearMonth mes = java.time.YearMonth.of(2099, 1);
        try {
            ServicioArchivosDatos.ResultadoSubida resultado =
                    servicioArchivos.agregarBloqueo(mes, "01d01h10m-31d23h40m:23,17,28,17");
            assertEquals("bloqueo.9901.txt", resultado.nombre());
            assertEquals(1, resultado.registrosAceptados());
            resultado = servicioArchivos.agregarBloqueo(mes, "02d00h00m-02d05h00m:10,10,10,20");
            assertEquals(2, resultado.registrosAceptados());
            assertThrows(ResponseStatusException.class, () -> servicioArchivos.agregarBloqueo(mes, "23,17,28,17"));
        } finally {
            servicioArchivos.eliminar("bloqueo.9901.txt");
        }
    }

    private static boolean esDe(String codigoParte, List<String> codigos) {
        return codigos.stream().anyMatch(codigo -> codigoParte.equals(codigo) || codigoParte.startsWith(codigo + "/"));
    }

    /** Cada parte de cada pedido esta en una ruta o en la lista de pendientes. */
    private static void assertTodosCubiertos(OperacionResponse estado) {
        ExperimentacionResponse.EjecucionDto plan = estado.corrida().ejecuciones().get(0);
        int cantidadEnRutas = plan.rutas().stream().flatMap(ruta -> ruta.paradas().stream())
                .mapToInt(ExperimentacionResponse.ParadaDto::cantidadProducto).sum();
        int cantidadPendiente = plan.pedidosSinAtender().stream()
                .mapToInt(ExperimentacionResponse.PedidoPendienteDto::cantidadProducto).sum();
        int registrada = estado.pedidos().stream().mapToInt(OperacionResponse.PedidoOperacionDto::cantidadProducto).sum();
        assertEquals(registrada, cantidadEnRutas + cantidadPendiente, "no se pierde ni se duplica producto");
    }

    private static int minutoDe(OperacionResponse estado, Instant instante) {
        return (int) ((instante.toEpochMilli() - estado.inicioMesEpochMs()) / 60_000);
    }

    /** Reloj que la prueba hace avanzar a voluntad. */
    private static final class RelojAjustable extends Clock {
        private volatile Instant instante;

        private RelojAjustable(Instant inicio) {
            this.instante = inicio;
        }

        void avanzar(Duration duracion) {
            instante = instante.plus(duracion);
        }

        @Override
        public ZoneId getZone() {
            return LIMA;
        }

        @Override
        public Clock withZone(ZoneId zona) {
            return this;
        }

        @Override
        public Instant instant() {
            return instante;
        }
    }
}
