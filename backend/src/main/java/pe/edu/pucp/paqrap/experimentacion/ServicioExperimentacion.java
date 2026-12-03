package pe.edu.pucp.paqrap.experimentacion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import pe.edu.pucp.paqrap.carga.MantenimientoProgramado;
import pe.edu.pucp.paqrap.carga.ResultadoCarga;
import pe.edu.pucp.paqrap.config.ConstantesPaqrap;
import pe.edu.pucp.paqrap.config.ParametrosAlmacen;
import pe.edu.pucp.paqrap.config.ParametrosOperacion;
import pe.edu.pucp.paqrap.dto.ExperimentacionResponse;
import pe.edu.pucp.paqrap.enums.TipoAlmacen;
import pe.edu.pucp.paqrap.model.Almacen;
import pe.edu.pucp.paqrap.model.Averia;
import pe.edu.pucp.paqrap.model.Bloqueo;
import pe.edu.pucp.paqrap.model.Nodo;
import pe.edu.pucp.paqrap.model.ParadaRuta;
import pe.edu.pucp.paqrap.model.Pedido;
import pe.edu.pucp.paqrap.model.PlanRutas;
import pe.edu.pucp.paqrap.model.Ruta;
import pe.edu.pucp.paqrap.model.UnidadTransporte;
import pe.edu.pucp.paqrap.planificador.Planificador;
import pe.edu.pucp.paqrap.planificador.agaestw.PlanificadorAgaEsTw;
import pe.edu.pucp.paqrap.planificador.comun.ContextoPlanificacion;
import pe.edu.pucp.paqrap.planificador.comun.EvaluadorCosto;
import pe.edu.pucp.paqrap.planificador.comun.GeneradorAleatorio;
import pe.edu.pucp.paqrap.planificador.iaco.PlanificadorIACO;

/**
 * Ejecuta la experimentacion numerica: carga un turno de los archivos del
 * cliente y resuelve ese mismo turno con el I-ACO, con el AGA-ES-TW o con
 * ambos, para poder compararlos (requisito no funcional (a) del caso).
 *
 * <p>Los dos algoritmos reciben un contexto construido una sola vez, con la
 * misma flota, los mismos pedidos y los mismos bloqueos. Lo unico que los
 * distingue es como deciden la asignacion.</p>
 */
@Service
public class ServicioExperimentacion {

    private static final Logger log = LoggerFactory.getLogger(ServicioExperimentacion.class);

    private static final int MAXIMO_RECHAZOS_REPORTADOS = 10;

    private final CatalogoDatos catalogoDatos;
    private final CargadorEscenario cargadorEscenario;
    private final PlanificadorIACO planificadorIACO;
    private final PlanificadorAgaEsTw planificadorAgaEsTw;
    private final EvaluadorCosto evaluadorCosto;
    private final GeneradorAleatorio generadorAleatorio;
    private final ParametrosOperacion parametrosOperacion;
    private final GestorAverias gestorAverias;

    public ServicioExperimentacion(CatalogoDatos catalogoDatos,
                                   CargadorEscenario cargadorEscenario,
                                   PlanificadorIACO planificadorIACO,
                                   PlanificadorAgaEsTw planificadorAgaEsTw,
                                   EvaluadorCosto evaluadorCosto,
                                   GeneradorAleatorio generadorAleatorio,
                                   ParametrosOperacion parametrosOperacion,
                                   GestorAverias gestorAverias) {
        this.catalogoDatos = catalogoDatos;
        this.cargadorEscenario = cargadorEscenario;
        this.planificadorIACO = planificadorIACO;
        this.planificadorAgaEsTw = planificadorAgaEsTw;
        this.evaluadorCosto = evaluadorCosto;
        this.generadorAleatorio = generadorAleatorio;
        this.parametrosOperacion = parametrosOperacion;
        this.gestorAverias = gestorAverias;
    }

    /** Valores vigentes de los almacenes: un administrador puede cambiarlos en caliente. */
    private ParametrosAlmacen parametrosAlmacen() {
        return parametrosOperacion.almacen();
    }

    public List<CatalogoDatos.ConjuntoDatos> listarConjuntos() {
        return catalogoDatos.listarConjuntos();
    }

    public ExperimentacionResponse ejecutar(ParametrosEjecucion parametros) {
        EscenarioTurno escenario = cargadorEscenario.cargar(parametros);
        long semilla = parametros.semilla() != null
                ? parametros.semilla() : generadorAleatorio.getSemillaPorDefecto();

        // El plan no conoce las averias de antemano: se aplican en el minuto en que ocurren.
        ContextoPlanificacion contexto = ContextoPlanificacion.crear(
                escenario.pedidosDelTurno(),
                escenario.flota(),
                escenario.almacenes(),
                escenario.bloqueosVigentes(),
                List.of(),
                escenario.minutoInicio());

        List<ExperimentacionResponse.EjecucionDto> ejecuciones = new ArrayList<>();
        String algoritmo = parametros.algoritmoSolicitado();

        if (algoritmo.equals("IACO") || algoritmo.equals("AMBOS")) {
            ejecuciones.add(ejecutarTurnoConAverias(planificadorIACO::ejecutar, contexto, escenario, semilla));
        }
        if (algoritmo.equals("AGAESTW") || algoritmo.equals("AMBOS")) {
            ejecuciones.add(ejecutarTurnoConAverias(planificadorAgaEsTw::ejecutar, contexto, escenario, semilla));
        }
        if (ejecuciones.isEmpty()) {
            throw new IllegalArgumentException("Algoritmo no reconocido: " + algoritmo);
        }

        log.info("Experimentacion sobre {} dia {}: {} algoritmo(s) con semilla {}",
                escenario.conjunto().archivoVentas(), escenario.dia(), ejecuciones.size(), semilla);

        List<ExperimentacionResponse.MantenimientoDto> mantenimientosProgramados = escenario.unidadesEnMantenimiento().stream()
                .map(codigo -> new ExperimentacionResponse.MantenimientoDto(
                        codigo,
                        escenario.dia(),
                        (escenario.dia() - 1) * ConstantesPaqrap.MINUTOS_POR_DIA,
                        escenario.dia() * ConstantesPaqrap.MINUTOS_POR_DIA))
                .toList();

        return new ExperimentacionResponse(aEscenarioDto(escenario, semilla, mantenimientosProgramados), ejecuciones);
    }

    public ExperimentacionResponse ejecutarCincoDias(ParametrosCincoDias parametros) {
        EscenarioCincoDias datosCincoDias = cargadorEscenario.cargarCincoDias(parametros);
        EscenarioTurno escenario = datosCincoDias.escenario();
        long semilla = parametros.semilla() != null
                ? parametros.semilla() : generadorAleatorio.getSemillaPorDefecto();

        List<ExperimentacionResponse.EjecucionDto> ejecuciones = new ArrayList<>();
        String algoritmo = parametros.algoritmoSolicitado();

        if (algoritmo.equals("IACO") || algoritmo.equals("AMBOS")) {
            ejecuciones.add(simularCincoDias(
                    planificadorIACO, PlanificadorIACO.NOMBRE, datosCincoDias, parametros, semilla));
        }
        if (algoritmo.equals("AGAESTW") || algoritmo.equals("AMBOS")) {
            ejecuciones.add(simularCincoDias(
                    planificadorAgaEsTw, PlanificadorAgaEsTw.NOMBRE, datosCincoDias, parametros, semilla));
        }
        if (ejecuciones.isEmpty()) {
            throw new IllegalArgumentException("Algoritmo no reconocido: " + algoritmo);
        }

        log.info("Simulacion 5D sobre {} dias {}-{}: {} algoritmo(s) con semilla {}",
                escenario.conjunto().archivoVentas(), parametros.diaInicio(), parametros.diaFin(), ejecuciones.size(), semilla);

        List<ExperimentacionResponse.MantenimientoDto> mantenimientosProgramados = new ArrayList<>();
        for (int dia = parametros.diaInicio(); dia <= parametros.diaFin(); dia++) {
            final int d = dia;
            for (pe.edu.pucp.paqrap.carga.MantenimientoProgramado m : datosCincoDias.mantenimientos()) {
                if (m.fecha().getDayOfMonth() == d && m.fecha().getMonthValue() % 2 == escenario.conjunto().mes() % 2) {
                    mantenimientosProgramados.add(new ExperimentacionResponse.MantenimientoDto(
                            m.codigoUnidad(),
                            d,
                            (d - 1) * ConstantesPaqrap.MINUTOS_POR_DIA,
                            d * ConstantesPaqrap.MINUTOS_POR_DIA));
                }
            }
        }

        return new ExperimentacionResponse(aEscenarioDto(escenario, semilla, mantenimientosProgramados), ejecuciones);
    }

    private ExperimentacionResponse.EjecucionDto simularCincoDias(
            Planificador planificador,
            String nombreAlgoritmo,
            EscenarioCincoDias datosCincoDias,
            ParametrosCincoDias parametros,
            long semillaBase) {

        EscenarioTurno escenario = datosCincoDias.escenario();
        List<MantenimientoProgramado> mantenimientos = datosCincoDias.mantenimientos();
        List<Bloqueo> bloqueosDelMes = datosCincoDias.bloqueosDelMes();

        int minutoInicio = parametros.minutoInicio();
        int duracionTurno = 8 * ConstantesPaqrap.MINUTOS_POR_HORA; // 480 min por turno
        int numTurnos = 15; // 5 dias * 3 turnos/dia = 15 turnos (120 h)

        List<Almacen> almacenesBase = cargadorEscenario.construirAlmacenes();
        Nodo ubicacionCentral = almacenesBase.get(0).getUbicacion();

        // Stock de almacenes intermedios
        int stockNO = parametrosAlmacen().stockMaximo();
        int stockEste = parametrosAlmacen().stockMaximo();
        int diaAnterior = -1;

        List<Pedido> pedidosPendientes = new ArrayList<>();
        Set<String> codigosAtendidos = new HashSet<>();
        List<Ruta> todasLasRutas = new ArrayList<>();
        List<Pedido> pedidosNoAsignados = new ArrayList<>();
        List<String> riesgosDeColapso = new ArrayList<>();

        double costoOperativoTotal = 0;
        double multasTotales = 0;
        long duracionComputoTotalMs = 0;
        long entregasFueraDePlazoTotales = 0;
        double distanciaTotalKm = 0;

        Map<String, Almacen> almacenActualPorUnidad = new HashMap<>();
        // Minuto en que cada unidad vuelve de su ultima ruta: una salida postergada
        // hasta el registro de sus pedidos puede pasar al turno siguiente.
        Map<String, Integer> libreDesdePorUnidad = new HashMap<>();
        List<GestorAverias.EventoAveria> eventosAveria = new ArrayList<>();
        BiFunction<ContextoPlanificacion, Long, PlanRutas> planificar = funcionDePlanificacion(planificador);

        for (int s = 0; s < numTurnos; s++) {
            int turnoInicio = minutoInicio + s * duracionTurno;
            int turnoFin = turnoInicio + duracionTurno;
            int diaActual = (turnoInicio / ConstantesPaqrap.MINUTOS_POR_DIA) + 1;

            // Recarga instantanea diaria a las 23:59:59 cada 24 horas
            if (diaAnterior != -1 && diaActual != diaAnterior) {
                stockNO = parametrosAlmacen().stockMaximo();
                stockEste = parametrosAlmacen().stockMaximo();
            }
            diaAnterior = diaActual;

            // Llegada de pedidos del turno
            for (Pedido p : escenario.pedidosDelTurno()) {
                if (p.getMinutoSimulacion() >= turnoInicio && p.getMinutoSimulacion() < turnoFin) {
                    pedidosPendientes.add(p);
                }
            }

            // Expiración de pedidos por plazo comprometido
            Iterator<Pedido> iter = pedidosPendientes.iterator();
            while (iter.hasNext()) {
                Pedido p = iter.next();
                if (p.getMinutoLimiteEntrega() <= turnoInicio) {
                    iter.remove();
                    if (!pedidosNoAsignados.contains(p)) {
                        pedidosNoAsignados.add(p);
                        riesgosDeColapso.add(String.format(
                                "Colapso logístico: Pedido %s (cliente %s, %d u) venció plazo (%d h) en minuto %d sin asignación",
                                p.getCodigo(), p.getClienteId(), p.getCantidadProducto(), p.getPlazoHoras(), p.getMinutoLimiteEntrega()));
                    }
                }
            }

            if (pedidosPendientes.isEmpty()) {
                continue;
            }

            // Priorizar pedidos mas criticos
            pedidosPendientes.sort(Comparator.comparingInt(Pedido::getMinutoLimiteEntrega));
            int maximoTurno = parametros.maximoPedidosPorTurnoEfectivo();
            List<Pedido> pedidosParaTurno = new ArrayList<>(
                    pedidosPendientes.subList(0, Math.min(pedidosPendientes.size(), maximoTurno)));

            // Flota operativa del turno considerando mantenimiento del dia y ubicacion tras retornos previos
            List<UnidadTransporte> flotaTurno = cargadorEscenario.construirFlota(
                    parametros.cantidadAutos(), parametros.cantidadMotos(), parametros.cantidadBicicletas(),
                    ubicacionCentral);
            for (UnidadTransporte unidad : flotaTurno) {
                Almacen almacenDondeEsta = almacenActualPorUnidad.get(unidad.getCodigo());
                if (almacenDondeEsta != null) {
                    unidad.setUbicacion(almacenDondeEsta.getUbicacion());
                }
                Integer libreDesde = libreDesdePorUnidad.get(unidad.getCodigo());
                if (libreDesde != null) {
                    unidad.ocuparHasta(libreDesde);
                }
            }
            cargadorEscenario.aplicarMantenimiento(flotaTurno, mantenimientos, escenario.conjunto().mes(), diaActual, turnoInicio);
            // Una unidad que sigue averiada al empezar el turno (T2 que cruza turnos, T3 de dos dias) no sale.
            registrarAveriasVigentes(flotaTurno, escenario.averias(), turnoInicio);

            // Averias inyectadas para este turno
            List<Averia> averiasTurno = escenario.averias().stream()
                    .filter(a -> a.getMinutoSimulacion() >= turnoInicio && a.getMinutoSimulacion() < turnoFin)
                    .toList();

            // Almacenes con stock vigente
            Almacen almCentral = new Almacen("ALM-CENTRAL", TipoAlmacen.CENTRAL, almacenesBase.get(0).getUbicacion(), parametrosAlmacen().stockMaximo());
            Almacen almNO = new Almacen("ALM-NOROESTE", TipoAlmacen.INTERMEDIO, almacenesBase.get(1).getUbicacion(), stockNO);
            Almacen almEste = new Almacen("ALM-ESTE", TipoAlmacen.INTERMEDIO, almacenesBase.get(2).getUbicacion(), stockEste);
            List<Almacen> almacenesTurno = List.of(almCentral, almNO, almEste);

            // Bloqueos vigentes en la ventana del turno y retorno de unidades
            int horizonteTurno = turnoFin + ConstantesPaqrap.MINUTOS_DURACION_TURNO;
            List<Bloqueo> bloqueosTurno = bloqueosDelMes.stream()
                    .filter(b -> b.getInicioMinuto() < horizonteTurno && b.getFinMinuto() > turnoInicio)
                    .toList();

            ContextoPlanificacion contextoTurno = ContextoPlanificacion.crear(
                    pedidosParaTurno, flotaTurno, almacenesTurno, bloqueosTurno, List.of(), turnoInicio);

            long semillaTurno = semillaBase + s * 37L;
            PlanRutas planTurno;
            if (planificador instanceof PlanificadorIACO iaco) {
                planTurno = iaco.ejecutar(contextoTurno, semillaTurno);
            } else if (planificador instanceof PlanificadorAgaEsTw aga) {
                planTurno = aga.ejecutar(contextoTurno, semillaTurno);
            } else {
                planTurno = planificador.planificarRutas(pedidosParaTurno, contextoTurno.unidadesOperativas(), almacenesTurno, bloqueosTurno, turnoInicio);
            }

            duracionComputoTotalMs += planTurno.getDuracionComputoMs();
            multasTotales += planTurno.getMultas();

            for (Ruta ruta : planTurno.getRutasConCarga()) {
                todasLasRutas.add(ruta);
                distanciaTotalKm += ruta.getDistanciaKm();
                costoOperativoTotal += evaluadorCosto.calcularCostoOperativo(ruta);
                entregasFueraDePlazoTotales += ruta.contarParadasFueraDePlazo();

                if (!ruta.getAlmacenOrigen().esCentral()) {
                    if ("ALM-NOROESTE".equals(ruta.getAlmacenOrigen().getCodigo())) {
                        stockNO = Math.max(0, stockNO - ruta.getCargaTotal());
                    } else if ("ALM-ESTE".equals(ruta.getAlmacenOrigen().getCodigo())) {
                        stockEste = Math.max(0, stockEste - ruta.getCargaTotal());
                    }
                }

                for (ParadaRuta parada : ruta.getParadas()) {
                    codigosAtendidos.add(parada.getPedido().getCodigo());
                    pedidosPendientes.remove(parada.getPedido());
                }

                // La unidad completó su retorno y queda estacionada en su almacenDestino
                almacenActualPorUnidad.put(ruta.getUnidadTransporte().getCodigo(), ruta.getAlmacenDestino());
                libreDesdePorUnidad.put(ruta.getUnidadTransporte().getCodigo(), ruta.getMinutoFin());
            }

            // Averias del turno: la unidad se detiene donde falla y sus pedidos se replanifican al instante.
            if (!averiasTurno.isEmpty()) {
                List<Almacen> almacenesAhora = List.of(almCentral,
                        new Almacen("ALM-NOROESTE", TipoAlmacen.INTERMEDIO, almacenesBase.get(1).getUbicacion(), stockNO),
                        new Almacen("ALM-ESTE", TipoAlmacen.INTERMEDIO, almacenesBase.get(2).getUbicacion(), stockEste));
                GestorAverias.Resultado resultadoAverias = gestorAverias.aplicar(
                        todasLasRutas, averiasTurno, escenario.averias(),
                        entornoMultiturno(parametros.cantidadAutos(), parametros.cantidadMotos(), parametros.cantidadBicicletas(),
                                ubicacionCentral, mantenimientos, escenario.conjunto().mes(), almacenesAhora, bloqueosDelMes, almCentral),
                        planificar, semillaTurno);
                eventosAveria.addAll(resultadoAverias.eventos());
                duracionComputoTotalMs += resultadoAverias.duracionComputoMs();
                multasTotales += resultadoAverias.multas();
                for (Ruta rescate : resultadoAverias.rutasRescate()) {
                    if ("ALM-NOROESTE".equals(rescate.getAlmacenOrigen().getCodigo())) {
                        stockNO = Math.max(0, stockNO - rescate.getCargaTotal());
                    } else if ("ALM-ESTE".equals(rescate.getAlmacenOrigen().getCodigo())) {
                        stockEste = Math.max(0, stockEste - rescate.getCargaTotal());
                    }
                }
                for (Pedido sinRescate : resultadoAverias.pedidosSinRescate()) {
                    if (sinRescate.getMinutoLimiteEntrega() > turnoFin + 60) {
                        // Aun hay tiempo: el turno siguiente lo vuelve a intentar.
                        if (!pedidosPendientes.contains(sinRescate)) {
                            pedidosPendientes.add(sinRescate);
                        }
                    } else if (!pedidosNoAsignados.contains(sinRescate)) {
                        pedidosNoAsignados.add(sinRescate);
                        riesgosDeColapso.add(String.format(
                                "Riesgo colapso: Pedido %s quedó sin unidad de rescate tras una avería (plazo %d h)",
                                sinRescate.getCodigo(), sinRescate.getPlazoHoras()));
                    }
                }
                recalcularEstadoFlota(todasLasRutas, almacenActualPorUnidad, libreDesdePorUnidad);
            }

            // Los pedidos no asignados en este turno se evaluan:
            for (Pedido noAsignado : planTurno.getPedidosNoAsignados()) {
                if (noAsignado.getMinutoLimiteEntrega() <= turnoFin + 60) {
                    pedidosPendientes.remove(noAsignado);
                    if (!pedidosNoAsignados.contains(noAsignado)) {
                        pedidosNoAsignados.add(noAsignado);
                        riesgosDeColapso.add(String.format(
                                "Riesgo colapso: Pedido %s sin asignación factible antes de su plazo (%d h)",
                                noAsignado.getCodigo(), noAsignado.getPlazoHoras()));
                    }
                }
            }
        }

        int minutoFinHorizonte = minutoInicio + numTurnos * duracionTurno;

        // Al finalizar los 5 dias, los pedidos pendientes no atendidos pasan a no asignados
        for (Pedido rem : pedidosPendientes) {
            if (!pedidosNoAsignados.contains(rem)) {
                pedidosNoAsignados.add(rem);
                if (rem.getMinutoLimiteEntrega() <= minutoFinHorizonte) {
                    riesgosDeColapso.add(String.format(
                            "Pedido %s sin asignar al finalizar la simulación de 5 días habiendo vencido su plazo (%d h)",
                            rem.getCodigo(), rem.getPlazoHoras()));
                }
            }
        }

        int pedidosVencidos = (int) pedidosNoAsignados.stream()
                .filter(p -> p.getMinutoLimiteEntrega() <= minutoFinHorizonte)
                .count();
        int pedidosEnEspera = pedidosNoAsignados.size() - pedidosVencidos;

        // Las averias interrumpen y agregan rutas: las metricas se calculan sobre el plan final.
        distanciaTotalKm = todasLasRutas.stream().mapToDouble(Ruta::getDistanciaKm).sum();
        costoOperativoTotal = todasLasRutas.stream().mapToDouble(evaluadorCosto::calcularCostoOperativo).sum();
        entregasFueraDePlazoTotales = todasLasRutas.stream().mapToLong(Ruta::contarParadasFueraDePlazo).sum();
        codigosAtendidos.clear();
        todasLasRutas.forEach(ruta -> ruta.getParadas().forEach(parada -> codigosAtendidos.add(parada.getPedido().getCodigo())));
        pedidosNoAsignados.removeIf(pedido -> codigosAtendidos.contains(pedido.getCodigo()));

        double fitness = 1.0 / (1.0 + costoOperativoTotal + multasTotales);
        int unidadesConRuta = (int) todasLasRutas.stream()
                .map(r -> r.getUnidadTransporte().getCodigo())
                .distinct()
                .count();

        ExperimentacionResponse.MetricasDto metricas = new ExperimentacionResponse.MetricasDto(
                escenario.pedidosDelTurno().size(),
                codigosAtendidos.size(),
                pedidosNoAsignados.size(),
                entregasFueraDePlazoTotales,
                unidadesConRuta,
                escenario.flota().size(),
                distanciaTotalKm,
                costoOperativoTotal,
                multasTotales,
                fitness,
                duracionComputoTotalMs,
                pedidosVencidos,
                pedidosEnEspera);

        List<ExperimentacionResponse.RutaDto> rutasDto = todasLasRutas.stream()
                .map(this::aRutaDto)
                .toList();

        return new ExperimentacionResponse.EjecucionDto(
                nombreAlgoritmo,
                metricas,
                rutasDto,
                pedidosNoAsignados.stream().map(p -> aPedidoPendienteDto(p, minutoFinHorizonte)).toList(),
                riesgosDeColapso,
                false, null, null, null,
                eventosAveria.stream().map(this::aEventoAveriaDto).toList());
    }

    public ExperimentacionResponse ejecutarColapso(ParametrosColapso parametros) {
        EscenarioColapso datosColapso = cargadorEscenario.cargarColapso(parametros);
        EscenarioTurno escenario = datosColapso.escenario();
        long semilla = parametros.semilla() != null
                ? parametros.semilla() : generadorAleatorio.getSemillaPorDefecto();

        List<ExperimentacionResponse.EjecucionDto> ejecuciones = new ArrayList<>();
        String algoritmo = parametros.algoritmoSolicitado();

        if (algoritmo.equals("IACO") || algoritmo.equals("AMBOS")) {
            ejecuciones.add(simularColapsoAlgoritmo(
                    planificadorIACO, PlanificadorIACO.NOMBRE, datosColapso, parametros, semilla));
        }
        if (algoritmo.equals("AGAESTW") || algoritmo.equals("AMBOS")) {
            ejecuciones.add(simularColapsoAlgoritmo(
                    planificadorAgaEsTw, PlanificadorAgaEsTw.NOMBRE, datosColapso, parametros, semilla));
        }
        if (ejecuciones.isEmpty()) {
            throw new IllegalArgumentException("Algoritmo no reconocido: " + algoritmo);
        }

        // Determinar colapso de referencia para el escenario
        ExperimentacionResponse.EjecucionDto colapsoRef = ejecuciones.stream()
                .filter(e -> Boolean.TRUE.equals(e.colapsoOcurrido()))
                .min(Comparator.comparingInt(e -> e.minutoColapso() != null ? e.minutoColapso() : Integer.MAX_VALUE))
                .orElse(ejecuciones.get(0));

        boolean colapsoGlobal = Boolean.TRUE.equals(colapsoRef.colapsoOcurrido());
        Integer minutoColapsoGlobal = colapsoRef.minutoColapso();
        String fechaHoraColapsoGlobal = colapsoRef.fechaHoraColapso();
        String motivoColapsoGlobal = colapsoRef.motivoColapso();

        int maxMinutoFin = ejecuciones.stream()
                .flatMap(e -> e.rutas().stream())
                .mapToInt(ExperimentacionResponse.RutaDto::minutoFin)
                .max()
                .orElse(escenario.minutoInicio() + 480);
        if (minutoColapsoGlobal != null) {
            maxMinutoFin = Math.max(maxMinutoFin, minutoColapsoGlobal);
        }

        List<ExperimentacionResponse.MantenimientoDto> mantenimientosProgramados = new ArrayList<>();
        for (int dia = parametros.diaInicio(); dia <= 31; dia++) {
            final int d = dia;
            for (pe.edu.pucp.paqrap.carga.MantenimientoProgramado m : datosColapso.mantenimientos()) {
                if (m.fecha().getDayOfMonth() == d && m.fecha().getMonthValue() % 2 == escenario.conjunto().mes() % 2) {
                    mantenimientosProgramados.add(new ExperimentacionResponse.MantenimientoDto(
                            m.codigoUnidad(),
                            d,
                            (d - 1) * ConstantesPaqrap.MINUTOS_POR_DIA,
                            d * ConstantesPaqrap.MINUTOS_POR_DIA));
                }
            }
        }

        ExperimentacionResponse.EscenarioDto escenarioDto = aEscenarioColapsoDto(
                escenario, semilla, maxMinutoFin, colapsoGlobal, minutoColapsoGlobal, fechaHoraColapsoGlobal, motivoColapsoGlobal,
                mantenimientosProgramados);

        log.info("Simulacion hasta el colapso sobre {} desde dia {}: {} algoritmo(s), colapso={}: {}",
                escenario.conjunto().archivoVentas(), parametros.diaInicio(), ejecuciones.size(), colapsoGlobal, motivoColapsoGlobal);

        return new ExperimentacionResponse(escenarioDto, ejecuciones);
    }

    private ExperimentacionResponse.EjecucionDto simularColapsoAlgoritmo(
            Planificador planificador,
            String nombreAlgoritmo,
            EscenarioColapso datosColapso,
            ParametrosColapso parametros,
            long semillaBase) {

        EscenarioTurno escenario = datosColapso.escenario();
        List<MantenimientoProgramado> mantenimientos = datosColapso.mantenimientos();
        List<Bloqueo> bloqueosDelMes = datosColapso.bloqueosDelMes();

        int minutoInicio = parametros.minutoInicio();
        int duracionTurno = 8 * ConstantesPaqrap.MINUTOS_POR_HORA; // 480 min por turno
        int diasRestantes = Math.max(1, 31 - parametros.diaInicio() + 1);
        int maxTurnos = diasRestantes * 3;

        List<Almacen> almacenesBase = cargadorEscenario.construirAlmacenes();
        Nodo ubicacionCentral = almacenesBase.get(0).getUbicacion();

        int stockNO = parametrosAlmacen().stockMaximo();
        int stockEste = parametrosAlmacen().stockMaximo();
        int diaAnterior = -1;

        List<Pedido> pedidosPendientes = new ArrayList<>();
        Set<String> codigosAtendidos = new HashSet<>();
        List<Ruta> todasLasRutas = new ArrayList<>();
        List<Pedido> pedidosNoAsignados = new ArrayList<>();
        List<String> riesgosDeColapso = new ArrayList<>();

        double costoOperativoTotal = 0;
        double multasTotales = 0;
        long duracionComputoTotalMs = 0;
        long entregasFueraDePlazoTotales = 0;
        double distanciaTotalKm = 0;

        boolean colapsado = false;
        Integer minutoColapso = null;
        String fechaHoraColapso = null;
        String motivoColapso = null;

        Map<String, Almacen> almacenActualPorUnidad = new HashMap<>();
        // Minuto en que cada unidad vuelve de su ultima ruta: una salida postergada
        // hasta el registro de sus pedidos puede pasar al turno siguiente.
        Map<String, Integer> libreDesdePorUnidad = new HashMap<>();
        List<GestorAverias.EventoAveria> eventosAveria = new ArrayList<>();
        BiFunction<ContextoPlanificacion, Long, PlanRutas> planificar = funcionDePlanificacion(planificador);

        for (int s = 0; s < maxTurnos; s++) {
            int turnoInicio = minutoInicio + s * duracionTurno;
            int turnoFin = turnoInicio + duracionTurno;
            int diaActual = (turnoInicio / ConstantesPaqrap.MINUTOS_POR_DIA) + 1;

            if (diaActual > 31) {
                break;
            }

            // Recarga instantanea diaria a las 23:59:59 cada 24 horas
            if (diaAnterior != -1 && diaActual != diaAnterior) {
                stockNO = parametrosAlmacen().stockMaximo();
                stockEste = parametrosAlmacen().stockMaximo();
            }
            diaAnterior = diaActual;

            // Llegada de pedidos del turno
            for (Pedido p : escenario.pedidosDelTurno()) {
                if (p.getMinutoSimulacion() >= turnoInicio && p.getMinutoSimulacion() < turnoFin) {
                    pedidosPendientes.add(p);
                }
            }

            // 1. Verificacion pre-turno: pedidos vencidos antes de ser asignados
            Iterator<Pedido> iter = pedidosPendientes.iterator();
            while (iter.hasNext()) {
                Pedido p = iter.next();
                if (p.getMinutoLimiteEntrega() <= turnoInicio) {
                    iter.remove();
                    if (!pedidosNoAsignados.contains(p)) {
                        pedidosNoAsignados.add(p);
                    }
                    if (!colapsado) {
                        colapsado = true;
                        minutoColapso = p.getMinutoLimiteEntrega();
                        motivoColapso = String.format(
                                "El pedido %s (cliente %s, %d u) venció su plazo comprometido de %d horas el %s antes de recibir asignación de ruta.",
                                p.getCodigo(), p.getClienteId(), p.getCantidadProducto(), p.getPlazoHoras(),
                                formatearMinutoAFechaHora(minutoColapso, escenario.conjunto().anio(), escenario.conjunto().mes()));
                        riesgosDeColapso.add(motivoColapso);
                    }
                }
            }

            if (colapsado) {
                fechaHoraColapso = formatearFechaHoraColapso(minutoColapso, escenario.conjunto().anio(), escenario.conjunto().mes());
                break;
            }

            if (pedidosPendientes.isEmpty()) {
                continue;
            }

            // Priorizar pedidos mas criticos
            pedidosPendientes.sort(Comparator.comparingInt(Pedido::getMinutoLimiteEntrega));
            int maximoTurno = parametros.maximoPedidosPorTurnoEfectivo();
            List<Pedido> pedidosParaTurno = new ArrayList<>(
                    pedidosPendientes.subList(0, Math.min(pedidosPendientes.size(), maximoTurno)));

            // Flota operativa del turno considerando mantenimiento y ubicacion tras retornos previos
            List<UnidadTransporte> flotaTurno = cargadorEscenario.construirFlota(
                    parametros.cantidadAutos(), parametros.cantidadMotos(), parametros.cantidadBicicletas(),
                    ubicacionCentral);
            for (UnidadTransporte unidad : flotaTurno) {
                Almacen almacenDondeEsta = almacenActualPorUnidad.get(unidad.getCodigo());
                if (almacenDondeEsta != null) {
                    unidad.setUbicacion(almacenDondeEsta.getUbicacion());
                }
                Integer libreDesde = libreDesdePorUnidad.get(unidad.getCodigo());
                if (libreDesde != null) {
                    unidad.ocuparHasta(libreDesde);
                }
            }
            cargadorEscenario.aplicarMantenimiento(flotaTurno, mantenimientos, escenario.conjunto().mes(), diaActual, turnoInicio);
            // Una unidad que sigue averiada al empezar el turno (T2 que cruza turnos, T3 de dos dias) no sale.
            registrarAveriasVigentes(flotaTurno, escenario.averias(), turnoInicio);

            // Averias inyectadas para este turno
            List<Averia> averiasTurno = escenario.averias().stream()
                    .filter(a -> a.getMinutoSimulacion() >= turnoInicio && a.getMinutoSimulacion() < turnoFin)
                    .toList();

            // Almacenes con stock vigente
            Almacen almCentral = new Almacen("ALM-CENTRAL", TipoAlmacen.CENTRAL, almacenesBase.get(0).getUbicacion(), parametrosAlmacen().stockMaximo());
            Almacen almNO = new Almacen("ALM-NOROESTE", TipoAlmacen.INTERMEDIO, almacenesBase.get(1).getUbicacion(), stockNO);
            Almacen almEste = new Almacen("ALM-ESTE", TipoAlmacen.INTERMEDIO, almacenesBase.get(2).getUbicacion(), stockEste);
            List<Almacen> almacenesTurno = List.of(almCentral, almNO, almEste);

            // Bloqueos vigentes en la ventana del turno y retorno de unidades
            int horizonteTurno = turnoFin + ConstantesPaqrap.MINUTOS_DURACION_TURNO;
            List<Bloqueo> bloqueosTurno = bloqueosDelMes.stream()
                    .filter(b -> b.getInicioMinuto() < horizonteTurno && b.getFinMinuto() > turnoInicio)
                    .toList();

            ContextoPlanificacion contextoTurno = ContextoPlanificacion.crear(
                    pedidosParaTurno, flotaTurno, almacenesTurno, bloqueosTurno, List.of(), turnoInicio);

            long semillaTurno = semillaBase + s * 37L;
            PlanRutas planTurno;
            if (planificador instanceof PlanificadorIACO iaco) {
                planTurno = iaco.ejecutar(contextoTurno, semillaTurno);
            } else if (planificador instanceof PlanificadorAgaEsTw aga) {
                planTurno = aga.ejecutar(contextoTurno, semillaTurno);
            } else {
                planTurno = planificador.planificarRutas(pedidosParaTurno, contextoTurno.unidadesOperativas(), almacenesTurno, bloqueosTurno, turnoInicio);
            }

            duracionComputoTotalMs += planTurno.getDuracionComputoMs();
            multasTotales += planTurno.getMultas();

            // Evaluar rutas y paradas
            for (Ruta ruta : planTurno.getRutasConCarga()) {
                todasLasRutas.add(ruta);
                distanciaTotalKm += ruta.getDistanciaKm();
                costoOperativoTotal += evaluadorCosto.calcularCostoOperativo(ruta);
                entregasFueraDePlazoTotales += ruta.contarParadasFueraDePlazo();

                if (!ruta.getAlmacenOrigen().esCentral()) {
                    if ("ALM-NOROESTE".equals(ruta.getAlmacenOrigen().getCodigo())) {
                        stockNO = Math.max(0, stockNO - ruta.getCargaTotal());
                    } else if ("ALM-ESTE".equals(ruta.getAlmacenOrigen().getCodigo())) {
                        stockEste = Math.max(0, stockEste - ruta.getCargaTotal());
                    }
                }

                for (ParadaRuta parada : ruta.getParadas()) {
                    codigosAtendidos.add(parada.getPedido().getCodigo());
                    pedidosPendientes.remove(parada.getPedido());

                    // 2. Verificacion en ruta: parada con entrega fuera del plazo comprometido
                    if (!colapsado && (!parada.cumplePlazo() || parada.getMinutoLlegada() > parada.getPedido().getMinutoLimiteEntrega())) {
                        colapsado = true;
                        minutoColapso = parada.getMinutoLlegada();
                        motivoColapso = String.format(
                                "El pedido %s asignado a la unidad %s (%s) llega el %s, excediendo el plazo comprometido de %d horas (límite: %s).",
                                parada.getPedido().getCodigo(), ruta.getUnidadTransporte().getCodigo(), ruta.getUnidadTransporte().getTipoUnidad(),
                                formatearMinutoAFechaHora(minutoColapso, escenario.conjunto().anio(), escenario.conjunto().mes()),
                                parada.getPedido().getPlazoHoras(),
                                formatearMinutoAFechaHora(parada.getPedido().getMinutoLimiteEntrega(), escenario.conjunto().anio(), escenario.conjunto().mes()));
                        riesgosDeColapso.add(motivoColapso);
                    }
                }

                // La unidad completó su retorno y queda estacionada en su almacenDestino
                almacenActualPorUnidad.put(ruta.getUnidadTransporte().getCodigo(), ruta.getAlmacenDestino());
                libreDesdePorUnidad.put(ruta.getUnidadTransporte().getCodigo(), ruta.getMinutoFin());
            }

            // Averias del turno: la unidad se detiene donde falla y sus pedidos se replanifican al instante.
            if (!averiasTurno.isEmpty()) {
                List<Almacen> almacenesAhora = List.of(almCentral,
                        new Almacen("ALM-NOROESTE", TipoAlmacen.INTERMEDIO, almacenesBase.get(1).getUbicacion(), stockNO),
                        new Almacen("ALM-ESTE", TipoAlmacen.INTERMEDIO, almacenesBase.get(2).getUbicacion(), stockEste));
                GestorAverias.Resultado resultadoAverias = gestorAverias.aplicar(
                        todasLasRutas, averiasTurno, escenario.averias(),
                        entornoMultiturno(parametros.cantidadAutos(), parametros.cantidadMotos(), parametros.cantidadBicicletas(),
                                ubicacionCentral, mantenimientos, escenario.conjunto().mes(), almacenesAhora, bloqueosDelMes, almCentral),
                        planificar, semillaTurno);
                eventosAveria.addAll(resultadoAverias.eventos());
                duracionComputoTotalMs += resultadoAverias.duracionComputoMs();
                multasTotales += resultadoAverias.multas();
                for (Ruta rescate : resultadoAverias.rutasRescate()) {
                    if ("ALM-NOROESTE".equals(rescate.getAlmacenOrigen().getCodigo())) {
                        stockNO = Math.max(0, stockNO - rescate.getCargaTotal());
                    } else if ("ALM-ESTE".equals(rescate.getAlmacenOrigen().getCodigo())) {
                        stockEste = Math.max(0, stockEste - rescate.getCargaTotal());
                    }
                    for (ParadaRuta parada : rescate.getParadas()) {
                        if (!colapsado && !parada.cumplePlazo()) {
                            colapsado = true;
                            minutoColapso = parada.getMinutoLlegada();
                            motivoColapso = String.format(
                                    "Tras una avería, el pedido %s reasignado a la unidad %s llega el %s, excediendo su plazo de %d horas.",
                                    parada.getPedido().getCodigo(), rescate.getUnidadTransporte().getCodigo(),
                                    formatearMinutoAFechaHora(minutoColapso, escenario.conjunto().anio(), escenario.conjunto().mes()),
                                    parada.getPedido().getPlazoHoras());
                            riesgosDeColapso.add(motivoColapso);
                        }
                    }
                }
                for (Pedido sinRescate : resultadoAverias.pedidosSinRescate()) {
                    if (sinRescate.getMinutoLimiteEntrega() > turnoFin + 60) {
                        if (!pedidosPendientes.contains(sinRescate)) {
                            pedidosPendientes.add(sinRescate);
                        }
                        continue;
                    }
                    if (!pedidosNoAsignados.contains(sinRescate)) {
                        pedidosNoAsignados.add(sinRescate);
                    }
                    if (!colapsado) {
                        colapsado = true;
                        minutoColapso = sinRescate.getMinutoLimiteEntrega();
                        motivoColapso = String.format(
                                "Avería sin capacidad de rescate: el pedido %s quedó sin unidad disponible y su plazo de %d h vence el %s.",
                                sinRescate.getCodigo(), sinRescate.getPlazoHoras(),
                                formatearMinutoAFechaHora(minutoColapso, escenario.conjunto().anio(), escenario.conjunto().mes()));
                        riesgosDeColapso.add(motivoColapso);
                    }
                }
                recalcularEstadoFlota(todasLasRutas, almacenActualPorUnidad, libreDesdePorUnidad);
            }

            // 3. Verificacion post-turno: pedidos no asignados cuyo plazo expira antes o al inicio del proximo turno
            for (Pedido noAsignado : planTurno.getPedidosNoAsignados()) {
                if (noAsignado.getMinutoLimiteEntrega() <= turnoFin + 60) {
                    pedidosPendientes.remove(noAsignado);
                    if (!pedidosNoAsignados.contains(noAsignado)) {
                        pedidosNoAsignados.add(noAsignado);
                    }
                    if (!colapsado) {
                        colapsado = true;
                        minutoColapso = noAsignado.getMinutoLimiteEntrega();
                        motivoColapso = String.format(
                                "Capacidad de flota desbordada: El pedido %s no pudo ser asignado y su plazo de entrega (%d h) vence el %s sin capacidad disponible.",
                                noAsignado.getCodigo(), noAsignado.getPlazoHoras(),
                                formatearMinutoAFechaHora(minutoColapso, escenario.conjunto().anio(), escenario.conjunto().mes()));
                        riesgosDeColapso.add(motivoColapso);
                    }
                }
            }

            if (colapsado) {
                fechaHoraColapso = formatearFechaHoraColapso(minutoColapso, escenario.conjunto().anio(), escenario.conjunto().mes());
                break;
            }
        }

        for (Pedido rem : pedidosPendientes) {
            if (!pedidosNoAsignados.contains(rem)) {
                pedidosNoAsignados.add(rem);
            }
        }

        int minutoFinHorizonte = colapsado && minutoColapso != null ? minutoColapso : escenario.minutoFin();
        int pedidosVencidos = (int) pedidosNoAsignados.stream()
                .filter(p -> p.getMinutoLimiteEntrega() <= minutoFinHorizonte)
                .count();
        int pedidosEnEspera = pedidosNoAsignados.size() - pedidosVencidos;

        // Las averias interrumpen y agregan rutas: las metricas se calculan sobre el plan final.
        distanciaTotalKm = todasLasRutas.stream().mapToDouble(Ruta::getDistanciaKm).sum();
        costoOperativoTotal = todasLasRutas.stream().mapToDouble(evaluadorCosto::calcularCostoOperativo).sum();
        entregasFueraDePlazoTotales = todasLasRutas.stream().mapToLong(Ruta::contarParadasFueraDePlazo).sum();
        codigosAtendidos.clear();
        todasLasRutas.forEach(ruta -> ruta.getParadas().forEach(parada -> codigosAtendidos.add(parada.getPedido().getCodigo())));
        pedidosNoAsignados.removeIf(pedido -> codigosAtendidos.contains(pedido.getCodigo()));

        double fitness = 1.0 / (1.0 + costoOperativoTotal + multasTotales);
        int unidadesConRuta = (int) todasLasRutas.stream()
                .map(r -> r.getUnidadTransporte().getCodigo())
                .distinct()
                .count();

        ExperimentacionResponse.MetricasDto metricas = new ExperimentacionResponse.MetricasDto(
                escenario.pedidosDelTurno().size(),
                codigosAtendidos.size(),
                pedidosNoAsignados.size(),
                entregasFueraDePlazoTotales,
                unidadesConRuta,
                escenario.flota().size(),
                distanciaTotalKm,
                costoOperativoTotal,
                multasTotales,
                fitness,
                duracionComputoTotalMs,
                pedidosVencidos,
                pedidosEnEspera);

        List<ExperimentacionResponse.RutaDto> rutasDto = todasLasRutas.stream()
                .map(this::aRutaDto)
                .toList();

        return new ExperimentacionResponse.EjecucionDto(
                nombreAlgoritmo,
                metricas,
                rutasDto,
                pedidosNoAsignados.stream().map(p -> aPedidoPendienteDto(p, minutoFinHorizonte)).toList(),
                riesgosDeColapso,
                colapsado,
                minutoColapso,
                fechaHoraColapso,
                motivoColapso,
                eventosAveria.stream().map(this::aEventoAveriaDto).toList());
    }

    private String formatearFechaHoraColapso(int minutoSimulacion, int anio, int mes) {
        int dia = (minutoSimulacion / ConstantesPaqrap.MINUTOS_POR_DIA) + 1;
        int resto = minutoSimulacion % ConstantesPaqrap.MINUTOS_POR_DIA;
        int hora = resto / ConstantesPaqrap.MINUTOS_POR_HORA;
        int minuto = resto % ConstantesPaqrap.MINUTOS_POR_HORA;
        return String.format("%02d/%02d/%04d %02d:%02d (Día %d · %02d:%02d)",
                dia, mes, anio, hora, minuto, dia, hora, minuto);
    }

    private String formatearMinutoAFechaHora(int minutoSimulacion, int anio, int mes) {
        int dia = (minutoSimulacion / ConstantesPaqrap.MINUTOS_POR_DIA) + 1;
        int resto = minutoSimulacion % ConstantesPaqrap.MINUTOS_POR_DIA;
        int hora = resto / ConstantesPaqrap.MINUTOS_POR_HORA;
        int minuto = resto % ConstantesPaqrap.MINUTOS_POR_HORA;
        return String.format("%02d/%02d/%04d a las %02d:%02d", dia, mes, anio, hora, minuto);
    }

    private ExperimentacionResponse.EscenarioDto aEscenarioColapsoDto(
            EscenarioTurno escenario, long semilla, int minutoFinEfectivo,
            boolean colapsoOcurrido, Integer minutoColapso, String fechaHoraColapso, String motivoColapso,
            List<ExperimentacionResponse.MantenimientoDto> mantenimientosProgramados) {
        List<ExperimentacionResponse.CargaDto> cargas = new ArrayList<>();
        cargas.add(aCargaDto(escenario.conjunto().archivoVentas(), escenario.resumenVentas()));
        if (escenario.conjunto().archivoBloqueos() != null) {
            cargas.add(aCargaDto(escenario.conjunto().archivoBloqueos(), escenario.resumenBloqueos()));
        }
        if (escenario.conjunto().archivoMantenimiento() != null) {
            cargas.add(aCargaDto(escenario.conjunto().archivoMantenimiento(), escenario.resumenMantenimiento()));
        }

        return new ExperimentacionResponse.EscenarioDto(
                escenario.conjunto().archivoVentas(),
                escenario.conjunto().archivoBloqueos(),
                escenario.conjunto().archivoMantenimiento(),
                escenario.conjunto().anio(),
                escenario.conjunto().mes(),
                escenario.dia(),
                escenario.minutoInicio(),
                minutoFinEfectivo,
                escenario.pedidosDelTurno().size(),
                escenario.pedidosDelMes(),
                escenario.bloqueosVigentes().size(),
                escenario.bloqueosDelMes(),
                semilla,
                cargas,
                escenario.almacenes().stream().map(this::aAlmacenDto).toList(),
                escenario.bloqueosVigentes().stream().map(this::aBloqueoDto).toList(),
                escenario.flota().stream().map(this::aUnidadDto).toList(),
                escenario.unidadesEnMantenimiento(),
                colapsoOcurrido,
                minutoColapso,
                fechaHoraColapso,
                motivoColapso,
                mantenimientosProgramados);
    }

    // ============================================================ MAPEO A DTO

    private ExperimentacionResponse.EscenarioDto aEscenarioDto(
            EscenarioTurno escenario, long semilla,
            List<ExperimentacionResponse.MantenimientoDto> mantenimientosProgramados) {
        List<ExperimentacionResponse.CargaDto> cargas = new ArrayList<>();
        cargas.add(aCargaDto(escenario.conjunto().archivoVentas(), escenario.resumenVentas()));
        if (escenario.conjunto().archivoBloqueos() != null) {
            cargas.add(aCargaDto(escenario.conjunto().archivoBloqueos(), escenario.resumenBloqueos()));
        }
        if (escenario.conjunto().archivoMantenimiento() != null) {
            cargas.add(aCargaDto(escenario.conjunto().archivoMantenimiento(), escenario.resumenMantenimiento()));
        }

        return new ExperimentacionResponse.EscenarioDto(
                escenario.conjunto().archivoVentas(),
                escenario.conjunto().archivoBloqueos(),
                escenario.conjunto().archivoMantenimiento(),
                escenario.conjunto().anio(),
                escenario.conjunto().mes(),
                escenario.dia(),
                escenario.minutoInicio(),
                escenario.minutoFin(),
                escenario.pedidosDelTurno().size(),
                escenario.pedidosDelMes(),
                escenario.bloqueosVigentes().size(),
                escenario.bloqueosDelMes(),
                semilla,
                cargas,
                escenario.almacenes().stream().map(this::aAlmacenDto).toList(),
                escenario.bloqueosVigentes().stream().map(this::aBloqueoDto).toList(),
                escenario.flota().stream().map(this::aUnidadDto).toList(),
                escenario.unidadesEnMantenimiento(),
                false,
                null,
                null,
                null,
                mantenimientosProgramados);
    }

    private ExperimentacionResponse.EscenarioDto aEscenarioDto(EscenarioTurno escenario, long semilla) {
        return aEscenarioDto(escenario, semilla, List.of());
    }

    private ExperimentacionResponse.CargaDto aCargaDto(String archivo, ResultadoCarga resumen) {
        return new ExperimentacionResponse.CargaDto(
                archivo,
                resumen.getRegistrosLeidos(),
                resumen.getRegistrosAceptados(),
                resumen.getRegistrosRechazados(),
                resumen.getDetalleRechazos().stream().limit(MAXIMO_RECHAZOS_REPORTADOS).toList());
    }

    private ExperimentacionResponse.AlmacenDto aAlmacenDto(Almacen almacen) {
        return new ExperimentacionResponse.AlmacenDto(
                almacen.getCodigo(),
                almacen.getTipoAlmacen().name(),
                almacen.getUbicacion().getX(),
                almacen.getUbicacion().getY(),
                almacen.getStockActual(),
                parametrosAlmacen().stockMaximo());
    }

    private ExperimentacionResponse.BloqueoDto aBloqueoDto(Bloqueo bloqueo) {
        List<int[]> nodos = bloqueo.getNodos().stream()
                .map(nodo -> new int[]{nodo.getX(), nodo.getY()})
                .toList();
        return new ExperimentacionResponse.BloqueoDto(
                bloqueo.getInicioMinuto(), bloqueo.getFinMinuto(), nodos);
    }

    private ExperimentacionResponse.UnidadDto aUnidadDto(UnidadTransporte unidad) {
        Nodo ubicacion = unidad.getUbicacion();
        return new ExperimentacionResponse.UnidadDto(
                unidad.getCodigo(),
                unidad.getTipoUnidad().name(),
                unidad.getEstado().name(),
                evaluadorCosto.obtenerCapacidad(unidad.getTipoUnidad()),
                evaluadorCosto.obtenerVelocidadKmH(unidad.getTipoUnidad()),
                evaluadorCosto.obtenerCostoPorKm(unidad.getTipoUnidad()),
                ubicacion != null ? ubicacion.getX() : 0,
                ubicacion != null ? ubicacion.getY() : 0);
    }

    private ExperimentacionResponse.EjecucionDto aEjecucionDto(PlanRutas plan, EscenarioTurno escenario) {
        List<ExperimentacionResponse.RutaDto> rutas = plan.getRutasConCarga().stream()
                .map(this::aRutaDto)
                .toList();

        int minutoFinHorizonte = escenario.minutoFin();
        int pedidosVencidos = (int) plan.getPedidosNoAsignados().stream()
                .filter(p -> p.getMinutoLimiteEntrega() <= minutoFinHorizonte)
                .count();
        int pedidosEnEspera = plan.getPedidosNoAsignados().size() - pedidosVencidos;

        ExperimentacionResponse.MetricasDto metricas = new ExperimentacionResponse.MetricasDto(
                escenario.pedidosDelTurno().size(),
                plan.getPedidosAtendidos(),
                plan.getPedidosNoAsignados().size(),
                plan.getEntregasFueraDePlazo(),
                rutas.size(),
                escenario.unidadesOperativas().size(),
                plan.getDistanciaTotalKm(),
                plan.getCostoOperativoTotal(),
                plan.getMultas(),
                plan.getFitness(),
                plan.getDuracionComputoMs(),
                pedidosVencidos,
                pedidosEnEspera);

        return new ExperimentacionResponse.EjecucionDto(
                plan.getAlgoritmo(),
                metricas,
                rutas,
                plan.getPedidosNoAsignados().stream().map(p -> aPedidoPendienteDto(p, minutoFinHorizonte)).toList(),
                plan.getRiesgosDeColapso());
    }

    private ExperimentacionResponse.RutaDto aRutaDto(Ruta ruta) {
        List<int[]> recorrido = ruta.getSecuenciaNodos().stream()
                .map(nodo -> new int[]{nodo.getX(), nodo.getY()})
                .toList();

        return new ExperimentacionResponse.RutaDto(
                ruta.getUnidadTransporte().getCodigo(),
                ruta.getUnidadTransporte().getTipoUnidad().name(),
                ruta.getAlmacenOrigen().getCodigo(),
                ruta.getAlmacenDestino() != null ? ruta.getAlmacenDestino().getCodigo() : ruta.getAlmacenOrigen().getCodigo(),
                ruta.getCargaTotal(),
                evaluadorCosto.obtenerCapacidad(ruta.getUnidadTransporte().getTipoUnidad()),
                ruta.getDistanciaKm(),
                evaluadorCosto.calcularCostoOperativo(ruta),
                ruta.getMinutoSalidaAlmacen(),
                ruta.getMinutoInicioRetorno(),
                ruta.getMinutoFin(),
                recorrido,
                ruta.getMinutosPorNodo(),
                ruta.getParadas().stream().map(this::aParadaDto).toList(),
                ruta.getMinutoInicioAlimentacion(),
                ruta.getMinutoFinAlimentacion(),
                ruta.isAlimentacionDentroDeVentana(),
                ruta.isInterrumpidaPorAveria()
                        ? new ExperimentacionResponse.AveriaRutaDto(
                                ruta.getAveria().name(), ruta.getMinutoAveria(), ruta.getMinutoDisponibleTrasAveria(),
                                ruta.getAlmacenTraslado() != null ? ruta.getAlmacenTraslado().getCodigo() : null,
                                ruta.getMinutoTraslado())
                        : null,
                ruta.isRescate());
    }

    private ExperimentacionResponse.ParadaDto aParadaDto(ParadaRuta parada) {
        Pedido pedido = parada.getPedido();
        return new ExperimentacionResponse.ParadaDto(
                pedido.getCodigo(),
                pedido.getClienteId(),
                pedido.getUbicacion().getX(),
                pedido.getUbicacion().getY(),
                pedido.getCantidadProducto(),
                pedido.getPlazoHoras(),
                pedido.getMinutoSimulacion(),
                pedido.getMinutoLimiteEntrega(),
                parada.getMinutoLlegada(),
                parada.getMinutoSalida(),
                parada.cumplePlazo(),
                parada.getHolguraMinutos(),
                parada.isReasignada());
    }

    // ============================================================ AVERIAS

    /**
     * Turno unico (1 dia): plan sin conocer las averias y, despues, cada
     * averia aplicada en su minuto con la replanificacion de sus pedidos.
     */
    private ExperimentacionResponse.EjecucionDto ejecutarTurnoConAverias(
            BiFunction<ContextoPlanificacion, Long, PlanRutas> planificar,
            ContextoPlanificacion contexto,
            EscenarioTurno escenario,
            long semilla) {
        PlanRutas plan = planificar.apply(contexto, semilla);
        if (escenario.averias().isEmpty()) {
            return aEjecucionDto(plan, escenario);
        }
        List<Ruta> rutas = new ArrayList<>(plan.getRutasConCarga());
        Almacen central = escenario.almacenes().stream().filter(Almacen::esCentral).findFirst()
                .orElse(escenario.almacenes().get(0));
        GestorAverias.Resultado resultado = gestorAverias.aplicar(
                rutas, escenario.averias(), escenario.averias(),
                new GestorAverias.EntornoSimulacion() {
                    @Override
                    public List<UnidadTransporte> flotaEn(int minuto) {
                        return copiarFlota(escenario.flota(), escenario.unidadesEnMantenimiento());
                    }

                    @Override
                    public List<Almacen> almacenesEn(int minuto) {
                        return escenario.almacenes();
                    }

                    @Override
                    public List<Bloqueo> bloqueosEn(int minuto) {
                        return escenario.bloqueosVigentes();
                    }

                    @Override
                    public Almacen almacenCentral() {
                        return central;
                    }
                },
                planificar, semilla);

        List<Pedido> noAsignados = new ArrayList<>(plan.getPedidosNoAsignados());
        List<String> riesgos = new ArrayList<>(plan.getRiesgosDeColapso());
        for (Pedido pedido : resultado.pedidosSinRescate()) {
            if (!noAsignados.contains(pedido)) {
                noAsignados.add(pedido);
                riesgos.add(String.format(
                        "Riesgo colapso: Pedido %s quedó sin unidad de rescate tras una avería (plazo %d h)",
                        pedido.getCodigo(), pedido.getPlazoHoras()));
            }
        }

        int minutoFinHorizonte = escenario.minutoFin();
        int vencidos = (int) noAsignados.stream().filter(p -> p.getMinutoLimiteEntrega() <= minutoFinHorizonte).count();
        double distancia = rutas.stream().mapToDouble(Ruta::getDistanciaKm).sum();
        double costo = rutas.stream().mapToDouble(evaluadorCosto::calcularCostoOperativo).sum();
        double multas = plan.getMultas() + resultado.multas();
        ExperimentacionResponse.MetricasDto metricas = new ExperimentacionResponse.MetricasDto(
                escenario.pedidosDelTurno().size(),
                rutas.stream().mapToInt(ruta -> ruta.getParadas().size()).sum(),
                noAsignados.size(),
                rutas.stream().mapToLong(Ruta::contarParadasFueraDePlazo).sum(),
                (int) rutas.stream().map(ruta -> ruta.getUnidadTransporte().getCodigo()).distinct().count(),
                escenario.unidadesOperativas().size(),
                distancia,
                costo,
                multas,
                1.0 / (1.0 + costo + multas),
                plan.getDuracionComputoMs() + resultado.duracionComputoMs(),
                vencidos,
                noAsignados.size() - vencidos);

        return new ExperimentacionResponse.EjecucionDto(
                plan.getAlgoritmo(),
                metricas,
                rutas.stream().sorted(Comparator.comparingInt(Ruta::getMinutoSalidaAlmacen)).map(this::aRutaDto).toList(),
                noAsignados.stream().map(p -> aPedidoPendienteDto(p, minutoFinHorizonte)).toList(),
                riesgos,
                false, null, null, null,
                resultado.eventos().stream().map(this::aEventoAveriaDto).toList());
    }

    /** Copias de la flota del escenario, para replanificar sin alterar la de otro algoritmo. */
    private static List<UnidadTransporte> copiarFlota(List<UnidadTransporte> flota, List<String> enMantenimiento) {
        List<UnidadTransporte> copia = new ArrayList<>(flota.size());
        for (UnidadTransporte unidad : flota) {
            UnidadTransporte nueva = new UnidadTransporte(unidad.getCodigo(), unidad.getTipoUnidad(), unidad.getUbicacion());
            if (enMantenimiento.contains(unidad.getCodigo())) {
                nueva.programarMantenimiento(unidad.getMinutoDisponibleDesde());
            }
            copia.add(nueva);
        }
        return copia;
    }

    /** Entorno de las simulaciones de varios turnos: flota con mantenimiento del dia, stock y bloqueos vigentes. */
    private GestorAverias.EntornoSimulacion entornoMultiturno(
            Integer autos, Integer motos, Integer bicicletas, Nodo ubicacionCentral,
            List<MantenimientoProgramado> mantenimientos, int mes,
            List<Almacen> almacenes, List<Bloqueo> bloqueosDelMes, Almacen central) {
        return new GestorAverias.EntornoSimulacion() {
            @Override
            public List<UnidadTransporte> flotaEn(int minuto) {
                List<UnidadTransporte> flota = cargadorEscenario.construirFlota(autos, motos, bicicletas, ubicacionCentral);
                cargadorEscenario.aplicarMantenimiento(flota, mantenimientos, mes,
                        minuto / ConstantesPaqrap.MINUTOS_POR_DIA + 1, minuto);
                return flota;
            }

            @Override
            public List<Almacen> almacenesEn(int minuto) {
                return almacenes;
            }

            @Override
            public List<Bloqueo> bloqueosEn(int minuto) {
                int horizonte = minuto + 2 * ConstantesPaqrap.MINUTOS_DURACION_TURNO;
                return bloqueosDelMes.stream()
                        .filter(b -> b.getInicioMinuto() < horizonte && b.getFinMinuto() > minuto)
                        .toList();
            }

            @Override
            public Almacen almacenCentral() {
                return central;
            }
        };
    }

    /** Las unidades cuya averia sigue vigente al empezar un turno quedan fuera de servicio hasta que se reparan. */
    private static void registrarAveriasVigentes(List<UnidadTransporte> flota, List<Averia> averias, int minuto) {
        for (UnidadTransporte unidad : flota) {
            for (Averia averia : averias) {
                if (averia.getUnidadTransporte().getCodigo().equals(unidad.getCodigo())
                        && averia.getMinutoSimulacion() <= minuto
                        && averia.calcularMinutoDisponibilidad() > minuto) {
                    unidad.registrarAveria(averia.getTipo(), averia.calcularMinutoDisponibilidad());
                }
            }
        }
    }

    /** Ubicacion y hora libre de cada unidad segun la ultima ruta que termina (tras interrumpir o agregar rutas). */
    private static void recalcularEstadoFlota(List<Ruta> rutas,
                                              Map<String, Almacen> almacenActualPorUnidad,
                                              Map<String, Integer> libreDesdePorUnidad) {
        almacenActualPorUnidad.clear();
        libreDesdePorUnidad.clear();
        for (Ruta ruta : rutas) {
            String codigo = ruta.getUnidadTransporte().getCodigo();
            Integer libre = libreDesdePorUnidad.get(codigo);
            if (libre == null || ruta.getMinutoFin() >= libre) {
                libreDesdePorUnidad.put(codigo, ruta.getMinutoFin());
                almacenActualPorUnidad.put(codigo, ruta.getAlmacenDestino());
            }
        }
    }

    private BiFunction<ContextoPlanificacion, Long, PlanRutas> funcionDePlanificacion(Planificador planificador) {
        if (planificador instanceof PlanificadorIACO iaco) {
            return iaco::ejecutar;
        }
        if (planificador instanceof PlanificadorAgaEsTw aga) {
            return aga::ejecutar;
        }
        return (contexto, semilla) -> planificador.planificarRutas(
                contexto.pedidos(), contexto.unidadesOperativas(), contexto.almacenes(), List.of(),
                contexto.minutoPlanificacion());
    }

    private ExperimentacionResponse.EventoAveriaDto aEventoAveriaDto(GestorAverias.EventoAveria evento) {
        return new ExperimentacionResponse.EventoAveriaDto(
                evento.codigoUnidad(),
                evento.tipo().name(),
                evento.minuto(),
                evento.lugar().getX(),
                evento.lugar().getY(),
                evento.enRuta(),
                evento.minutoDisponible(),
                evento.almacenTraslado(),
                evento.minutoTraslado(),
                evento.pedidosReasignados(),
                evento.unidadesRescate(),
                evento.pedidosSinRescate());
    }

    private ExperimentacionResponse.PedidoPendienteDto aPedidoPendienteDto(Pedido pedido) {
        return aPedidoPendienteDto(pedido, Integer.MAX_VALUE);
    }

    private ExperimentacionResponse.PedidoPendienteDto aPedidoPendienteDto(Pedido pedido, int minutoFinHorizonte) {
        boolean fueraDeHorizonte = pedido.getMinutoLimiteEntrega() > minutoFinHorizonte;
        return new ExperimentacionResponse.PedidoPendienteDto(
                pedido.getCodigo(),
                pedido.getClienteId(),
                pedido.getUbicacion().getX(),
                pedido.getUbicacion().getY(),
                pedido.getCantidadProducto(),
                pedido.getPlazoHoras(),
                pedido.getMinutoSimulacion(),
                pedido.getMinutoLimiteEntrega(),
                fueraDeHorizonte);
    }
}
