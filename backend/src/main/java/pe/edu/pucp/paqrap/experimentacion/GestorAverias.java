package pe.edu.pucp.paqrap.experimentacion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import pe.edu.pucp.paqrap.config.ConstantesPaqrap;
import pe.edu.pucp.paqrap.enums.TipoAveria;
import pe.edu.pucp.paqrap.model.Almacen;
import pe.edu.pucp.paqrap.model.Averia;
import pe.edu.pucp.paqrap.model.Bloqueo;
import pe.edu.pucp.paqrap.model.Nodo;
import pe.edu.pucp.paqrap.model.Pedido;
import pe.edu.pucp.paqrap.model.PlanRutas;
import pe.edu.pucp.paqrap.model.Ruta;
import pe.edu.pucp.paqrap.model.UnidadTransporte;
import pe.edu.pucp.paqrap.planificador.comun.ContextoPlanificacion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.IntFunction;

/**
 * Aplica las averias en el instante en que ocurren, igual en los tres
 * escenarios (RF-05, RF-06, RF-22):
 *
 * <ol>
 *   <li>Si la unidad esta en ruta, se detiene en el nodo donde fallo: conserva
 *       las entregas ya hechas y no avanza mas.</li>
 *   <li>Las rutas que iba a empezar mientras esta averiada se cancelan.</li>
 *   <li>Los pedidos que llevaba o que tenia asignados se replanifican con el
 *       mismo algoritmo desde el minuto de la averia, con la flota que sigue
 *       operativa, empezando por el plazo mas critico.</li>
 *   <li>En T2 y T3 la unidad y su carga pasan al almacen central (Q&amp;A del
 *       cliente) tras un maximo de 4 h en el lugar; en T1 se repara alli.</li>
 * </ol>
 *
 * <p>El plan original no "adivina" la averia: la unidad trabaja con
 * normalidad hasta que falla, como ocurriria en la operacion real.</p>
 */
@Component
public class GestorAverias {

    private static final Logger log = LoggerFactory.getLogger(GestorAverias.class);

    /** Maximo tiempo que una unidad con averia T2/T3 permanece en el lugar antes del traslado. */
    private static final int MINUTOS_MAXIMOS_EN_EL_LUGAR = 4 * ConstantesPaqrap.MINUTOS_POR_HORA;

    /** Lo que el escenario sabe de la ciudad en cada instante. */
    public interface EntornoSimulacion {
        /** Flota del escenario en ese minuto, ya con mantenimientos aplicados. */
        List<UnidadTransporte> flotaEn(int minuto);

        List<Almacen> almacenesEn(int minuto);

        List<Bloqueo> bloqueosEn(int minuto);

        Almacen almacenCentral();
    }

    /** Lo que paso con una averia, para el visualizador y los reportes. */
    public record EventoAveria(
            String codigoUnidad,
            TipoAveria tipo,
            int minuto,
            Nodo lugar,
            boolean enRuta,
            int minutoDisponible,
            String almacenTraslado,
            Integer minutoTraslado,
            List<String> pedidosReasignados,
            List<String> unidadesRescate,
            List<String> pedidosSinRescate) {
    }

    public record Resultado(
            List<Ruta> rutasRescate,
            List<Pedido> pedidosSinRescate,
            List<EventoAveria> eventos,
            long duracionComputoMs,
            double multas) {
    }

    /**
     * Aplica, en orden cronologico, las averias indicadas sobre las rutas ya
     * planificadas. Modifica {@code rutas}: interrumpe, cancela y agrega las
     * rutas de rescate.
     *
     * @param averiasAAplicar averias que ocurren en el tramo que se procesa
     * @param todasLasAverias todas las averias del escenario, para saber que unidades siguen caidas
     */
    public Resultado aplicar(List<Ruta> rutas,
                             List<Averia> averiasAAplicar,
                             List<Averia> todasLasAverias,
                             EntornoSimulacion entorno,
                             BiFunction<ContextoPlanificacion, Long, PlanRutas> planificar,
                             long semilla) {
        List<Ruta> rescates = new ArrayList<>();
        List<Pedido> sinRescate = new ArrayList<>();
        List<EventoAveria> eventos = new ArrayList<>();
        long computoMs = 0;
        double multas = 0;

        List<Averia> ordenadas = averiasAAplicar.stream()
                .sorted(Comparator.comparingInt(Averia::getMinutoSimulacion))
                .toList();

        for (Averia averia : ordenadas) {
            int minuto = averia.getMinutoSimulacion();
            String codigo = averia.getUnidadTransporte().getCodigo();
            int disponible = averia.calcularMinutoDisponibilidad();
            boolean conTraslado = averia.getTipo() != TipoAveria.TIPO_1;
            Almacen central = entorno.almacenCentral();
            Integer minutoTraslado = conTraslado ? Math.min(disponible, minuto + MINUTOS_MAXIMOS_EN_EL_LUGAR) : null;

            List<Pedido> huerfanos = new ArrayList<>();
            boolean enRuta = false;
            Nodo lugar = ubicacionEn(rutas, codigo, minuto, central);

            Iterator<Ruta> iterador = rutas.iterator();
            List<Ruta> interrumpidas = new ArrayList<>();
            while (iterador.hasNext()) {
                Ruta ruta = iterador.next();
                if (!ruta.getUnidadTransporte().getCodigo().equals(codigo) || ruta.isInterrumpidaPorAveria()) {
                    continue;
                }
                if (ruta.getMinutoSalidaAlmacen() < minuto && ruta.getMinutoFin() > minuto) {
                    interrumpidas.add(ruta);
                } else if (ruta.getMinutoSalidaAlmacen() >= minuto && ruta.getMinutoSalidaAlmacen() < disponible) {
                    huerfanos.addAll(ruta.getPedidosAsignados());
                    iterador.remove();
                }
            }
            for (Ruta ruta : interrumpidas) {
                huerfanos.addAll(ruta.interrumpirPorAveria(
                        averia.getTipo(), minuto, disponible, conTraslado ? central : null, minutoTraslado));
                lugar = ruta.getNodoFinal();
                enRuta = true;
            }

            List<String> unidadesRescate = new ArrayList<>();
            List<String> pedidosSinRescate = new ArrayList<>();
            if (!huerfanos.isEmpty()) {
                List<UnidadTransporte> flota = flotaDisponible(entorno.flotaEn(minuto), rutas, todasLasAverias, minuto, central);
                ContextoPlanificacion contexto = ContextoPlanificacion.crear(
                        huerfanos, flota, entorno.almacenesEn(minuto), entorno.bloqueosEn(minuto), List.of(), minuto);
                PlanRutas plan = planificar.apply(contexto, semilla + minuto);
                computoMs += plan.getDuracionComputoMs();
                multas += plan.getMultas();
                for (Ruta rescate : plan.getRutasConCarga()) {
                    rescate.marcarRescate();
                    rutas.add(rescate);
                    rescates.add(rescate);
                    if (!unidadesRescate.contains(rescate.getUnidadTransporte().getCodigo())) {
                        unidadesRescate.add(rescate.getUnidadTransporte().getCodigo());
                    }
                }
                plan.getPedidosNoAsignados().forEach(pedido -> pedidosSinRescate.add(pedido.getCodigo()));
                sinRescate.addAll(plan.getPedidosNoAsignados());
            }

            log.info("Averia {} de {} en el minuto {}: {} pedido(s) replanificados con {}, {} sin rescate",
                    averia.getTipo(), codigo, minuto, huerfanos.size(), unidadesRescate, pedidosSinRescate.size());
            eventos.add(new EventoAveria(
                    codigo, averia.getTipo(), minuto, lugar, enRuta, disponible,
                    conTraslado ? central.getCodigo() : null, minutoTraslado,
                    huerfanos.stream().map(Pedido::getCodigo).toList(), unidadesRescate, pedidosSinRescate));
        }
        return new Resultado(rescates, sinRescate, eventos, computoMs, multas);
    }

    /**
     * Prepara la flota para replanificar en un minuto dado: las unidades
     * averiadas en ese instante quedan fuera, y cada una de las demas sale
     * desde donde termina su ultimo recorrido y no antes de terminarlo.
     */
    private static List<UnidadTransporte> flotaDisponible(List<UnidadTransporte> flota,
                                                          List<Ruta> rutas,
                                                          List<Averia> averias,
                                                          int minuto,
                                                          Almacen central) {
        for (UnidadTransporte unidad : flota) {
            for (Averia averia : averias) {
                if (averia.getUnidadTransporte().getCodigo().equals(unidad.getCodigo())
                        && averia.getMinutoSimulacion() <= minuto
                        && averia.calcularMinutoDisponibilidad() > minuto) {
                    unidad.registrarAveria(averia.getTipo(), averia.calcularMinutoDisponibilidad());
                }
            }
            Ruta ultima = null;
            for (Ruta ruta : rutas) {
                if (ruta.getUnidadTransporte().getCodigo().equals(unidad.getCodigo())
                        && (ruta.getMinutoSalidaAlmacen() <= minuto || ruta.getMinutoFin() > minuto)
                        && (ultima == null || ruta.getMinutoFin() > ultima.getMinutoFin())) {
                    ultima = ruta;
                }
            }
            if (ultima != null) {
                unidad.setUbicacion(ultima.getAlmacenDestino().getUbicacion());
                if (ultima.getMinutoFin() > minuto) {
                    unidad.ocuparHasta(ultima.getMinutoFin());
                }
            } else if (unidad.getUbicacion() == null) {
                unidad.setUbicacion(central.getUbicacion());
            }
        }
        return flota;
    }

    /** Donde esta la unidad en un minuto: en ruta, o en el almacen donde termino la ultima. */
    private static Nodo ubicacionEn(List<Ruta> rutas, String codigo, int minuto, Almacen central) {
        Ruta ultima = null;
        for (Ruta ruta : rutas) {
            if (ruta.getUnidadTransporte().getCodigo().equals(codigo)
                    && ruta.getMinutoFin() <= minuto
                    && (ultima == null || ruta.getMinutoFin() > ultima.getMinutoFin())) {
                ultima = ruta;
            }
        }
        return ultima != null ? ultima.getNodoFinal() : central.getUbicacion();
    }
}
