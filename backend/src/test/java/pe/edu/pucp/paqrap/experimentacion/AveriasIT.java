package pe.edu.pucp.paqrap.experimentacion;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import pe.edu.pucp.paqrap.dto.ExperimentacionResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Una averia saca de servicio a la unidad en el minuto en que ocurre, en
 * los tres escenarios: si estaba en ruta se detiene alli, no recorre nada
 * mientras dura y sus pedidos se replanifican con otras unidades.
 */
@SpringBootTest
@ActiveProfiles("local")
class AveriasIT {

    private static final String ARCHIVO = "ventas.202610.txt";

    @Autowired
    private ServicioExperimentacion servicio;

    private static ParametrosEjecucion unDia(List<ParametrosEjecucion.AveriaSolicitada> averias) {
        return new ParametrosEjecucion(ARCHIVO, 3, 7, 8, 120, "IACO", 20260917L, null, null, null, averias);
    }

    @Test
    @DisplayName("1 dia: la unidad averiada en plena ruta se detiene y sus pedidos pasan a una ruta de rescate")
    void averiaEnRutaUnDia() {
        ExperimentacionResponse.EjecucionDto base = servicio.ejecutar(unDia(List.of())).ejecuciones().get(0);
        ExperimentacionResponse.RutaDto ruta = base.rutas().stream()
                .filter(candidata -> candidata.paradas().size() >= 2)
                .findFirst().orElseThrow();
        int minuto = (ruta.minutoSalida() + ruta.paradas().get(0).minutoLlegada()) / 2 + 1;

        ExperimentacionResponse.EjecucionDto conAveria = servicio.ejecutar(unDia(List.of(
                new ParametrosEjecucion.AveriaSolicitada(ruta.codigoUnidad(), "TIPO_2", minuto)))).ejecuciones().get(0);

        ExperimentacionResponse.EventoAveriaDto evento = conAveria.eventosAveria().get(0);
        assertTrue(evento.enRuta(), "la unidad estaba en ruta al averiarse");
        assertFalse(evento.pedidosReasignados().isEmpty());
        assertEquals("ALM-CENTRAL", evento.almacenTraslado(), "en T2 la unidad pasa al almacen central");

        List<ExperimentacionResponse.RutaDto> propias = conAveria.rutas().stream()
                .filter(candidata -> candidata.codigoUnidad().equals(ruta.codigoUnidad())).toList();
        ExperimentacionResponse.RutaDto interrumpida = propias.stream()
                .filter(candidata -> candidata.averia() != null).findFirst().orElseThrow();
        assertEquals(minuto, interrumpida.minutoFin(), "la ruta termina en el minuto de la averia");
        assertTrue(interrumpida.paradas().stream().allMatch(parada -> parada.minutoLlegada() <= minuto),
                "solo conserva las entregas hechas antes de fallar");
        assertTrue(propias.stream().noneMatch(candidata ->
                        candidata.averia() == null && candidata.minutoSalida() < evento.minutoDisponible()
                                && candidata.minutoFin() > minuto),
                "la unidad no circula mientras dura la averia");

        List<String> rescatados = conAveria.rutas().stream().filter(ExperimentacionResponse.RutaDto::rescate)
                .flatMap(rescate -> rescate.paradas().stream().map(ExperimentacionResponse.ParadaDto::codigoPedido))
                .toList();
        List<String> sinRescate = evento.pedidosSinRescate();
        assertTrue(evento.pedidosReasignados().stream().allMatch(codigo -> rescatados.contains(codigo) || sinRescate.contains(codigo)),
                "cada pedido de la unidad averiada se replanifica o queda reportado sin rescate");
    }

    @Test
    @DisplayName("5 dias: una averia T3 deja a la unidad fuera de servicio dos dias y sus pedidos se reasignan")
    void averiaTipoTresCincoDias() {
        ParametrosCincoDias parametros = new ParametrosCincoDias(ARCHIVO, 3, 7, 80, "IACO", 20260917L, null, null, null,
                List.of(new ParametrosCincoDias.AveriaSolicitada5D("TA01", "TIPO_3", 3, 8, null)));
        ExperimentacionResponse.EjecucionDto ejecucion = servicio.ejecutarCincoDias(parametros).ejecuciones().get(0);

        ExperimentacionResponse.EventoAveriaDto evento = ejecucion.eventosAveria().get(0);
        assertNotNull(evento);
        int inicio = evento.minuto();
        int fin = evento.minutoDisponible();
        assertTrue(fin - inicio >= 2 * 1440, "una averia T3 dura al menos dos dias");
        assertTrue(ejecucion.rutas().stream()
                        .filter(ruta -> ruta.codigoUnidad().equals("TA01") && ruta.averia() == null)
                        .noneMatch(ruta -> ruta.minutoSalida() < fin && ruta.minutoFin() > inicio),
                "TA01 no recorre ninguna ruta mientras esta averiada");
    }
}
