package pe.edu.pucp.paqrap.experimentacion;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import pe.edu.pucp.paqrap.config.ConstantesPaqrap;

/**
 * Parametros con los que el visualizador lanza la simulacion continua
 * hasta alcanzar el colapso logistico.
 *
 * <p>La simulacion arranca en el dia y hora seleccionados y se ejecuta
 * turno a turno (8 horas cada uno) de forma continua. Se detiene unicamente
 * cuando el sistema o la flota ya no son capaces de asegurar que los pedidos
 * lleguen dentro del plazo comprometido (maximo 36 h para regulares, o
 * 4, 8, 12 o 18 h para entregas priorizadas).</p>
 *
 * @param archivoVentas archivo de ventas del mes (ventas.aaaamm.txt)
 * @param diaInicio dia del mes en que arranca la simulacion (1 a 31)
 * @param horaInicio hora de inicio del primer turno (0 a 23, por defecto 7)
 * @param maximoPedidosPorTurno tope de pedidos por turno (por defecto 60)
 * @param algoritmo IACO, AGAESTW o AMBOS
 * @param semilla semilla de la aleatoriedad; nula para usar la configurada
 * @param cantidadAutos autos de la flota; nulo para usar la configurada
 * @param cantidadMotos motos de la flota; nulo para usar la configurada
 * @param cantidadBicicletas bicicletas de la flota; nulo para usar la configurada
 * @param averias averias programadas a lo largo de la simulacion
 * @param pedidosAdicionales pedidos registrados por el usuario (manual o archivo)
 */
public record ParametrosColapso(
        @NotBlank String archivoVentas,
        @Min(1) @Max(31) int diaInicio,
        @Min(0) @Max(23) Integer horaInicio,
        @Min(0) @Max(59) Integer minutoDeInicio,
        @Min(0) @Max(59) Integer segundoDeInicio,
        @Min(1) @Max(400) Integer maximoPedidosPorTurno,
        String algoritmo,
        Long semilla,
        @Min(0) @Max(1000) Integer cantidadAutos,
        @Min(0) @Max(1000) Integer cantidadMotos,
        @Min(0) @Max(1000) Integer cantidadBicicletas,
        List<ParametrosCincoDias.AveriaSolicitada5D> averias,
        @Valid List<PedidoAdicional> pedidosAdicionales) {

    /** Constructor sin pedidos adicionales, compatible con las llamadas previas. */
    public ParametrosColapso(String archivoVentas, int diaInicio, Integer horaInicio,
                             Integer maximoPedidosPorTurno, String algoritmo, Long semilla,
                             Integer cantidadAutos, Integer cantidadMotos, Integer cantidadBicicletas,
                             List<ParametrosCincoDias.AveriaSolicitada5D> averias) {
        this(archivoVentas, diaInicio, horaInicio, 0, 0, maximoPedidosPorTurno, algoritmo, semilla,
                cantidadAutos, cantidadMotos, cantidadBicicletas, averias, List.of());
    }

    /** Constructor con pedidos adicionales y sin minuto/segundo personalizados. */
    public ParametrosColapso(String archivoVentas, int diaInicio, Integer horaInicio,
                             Integer maximoPedidosPorTurno, String algoritmo, Long semilla,
                             Integer cantidadAutos, Integer cantidadMotos, Integer cantidadBicicletas,
                             List<ParametrosCincoDias.AveriaSolicitada5D> averias,
                             List<PedidoAdicional> pedidosAdicionales) {
        this(archivoVentas, diaInicio, horaInicio, 0, 0, maximoPedidosPorTurno, algoritmo, semilla,
                cantidadAutos, cantidadMotos, cantidadBicicletas, averias, pedidosAdicionales);
    }

    public List<PedidoAdicional> pedidosAdicionalesSeguros() {
        return pedidosAdicionales == null ? List.of() : pedidosAdicionales;
    }

    public int horaInicioEfectiva() {
        return horaInicio != null ? horaInicio : 7;
    }

    public int minutoDeInicioEfectivo() {
        return minutoDeInicio != null ? Math.max(0, Math.min(59, minutoDeInicio)) : 0;
    }

    public int segundoDeInicioEfectivo() {
        return segundoDeInicio != null ? Math.max(0, Math.min(59, segundoDeInicio)) : 0;
    }

    public int maximoPedidosPorTurnoEfectivo() {
        // Sin tope explicito se usan todos los pedidos del turno (B15: datos sin reduccion).
        return maximoPedidosPorTurno != null ? maximoPedidosPorTurno : 400;
    }

    public int minutoInicio() {
        return (diaInicio - 1) * ConstantesPaqrap.MINUTOS_POR_DIA
                + horaInicioEfectiva() * ConstantesPaqrap.MINUTOS_POR_HORA
                + minutoDeInicioEfectivo();
    }

    public String algoritmoSolicitado() {
        return algoritmo == null || algoritmo.isBlank() ? "AMBOS" : algoritmo.toUpperCase();
    }

    public List<ParametrosCincoDias.AveriaSolicitada5D> averiasSeguras() {
        return averias == null ? List.of() : averias;
    }
}
