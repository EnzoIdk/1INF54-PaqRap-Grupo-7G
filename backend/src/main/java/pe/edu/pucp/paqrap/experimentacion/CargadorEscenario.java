package pe.edu.pucp.paqrap.experimentacion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import pe.edu.pucp.paqrap.carga.LectorBloqueos;
import pe.edu.pucp.paqrap.carga.LectorMantenimiento;
import pe.edu.pucp.paqrap.carga.LectorVentas;
import pe.edu.pucp.paqrap.carga.MantenimientoProgramado;
import pe.edu.pucp.paqrap.carga.ResultadoCarga;
import pe.edu.pucp.paqrap.config.ConstantesPaqrap;
import pe.edu.pucp.paqrap.config.ParametrosAlmacen;
import pe.edu.pucp.paqrap.config.ParametrosFlota;
import pe.edu.pucp.paqrap.config.ParametrosOperacion;
import pe.edu.pucp.paqrap.enums.TipoAlmacen;
import pe.edu.pucp.paqrap.enums.TipoAveria;
import pe.edu.pucp.paqrap.enums.TipoUnidad;
import pe.edu.pucp.paqrap.exception.CargaArchivoException;
import pe.edu.pucp.paqrap.exception.PedidoInvalidoException;
import pe.edu.pucp.paqrap.model.Almacen;
import pe.edu.pucp.paqrap.model.Averia;
import pe.edu.pucp.paqrap.model.Bloqueo;
import pe.edu.pucp.paqrap.model.Nodo;
import pe.edu.pucp.paqrap.model.Pedido;
import pe.edu.pucp.paqrap.model.UnidadTransporte;

/**
 * Construye el escenario de un turno a partir de los archivos del cliente.
 *
 * <p>Usa los mismos lectores que el resto del sistema ({@code carga}), de
 * modo que la experimentacion numerica consume exactamente los datos que
 * consumira la simulacion: si un registro se rechaza aqui, se rechaza en
 * todas partes (STD 4.7).</p>
 */
@Component
public class CargadorEscenario {

    private static final Logger log = LoggerFactory.getLogger(CargadorEscenario.class);

    private final LocalizadorArchivosDatos localizador;
    private final CatalogoDatos catalogoDatos;
    private final LectorVentas lectorVentas;
    private final LectorBloqueos lectorBloqueos;
    private final LectorMantenimiento lectorMantenimiento;
    private final ParametrosOperacion parametrosOperacion;

    public CargadorEscenario(LocalizadorArchivosDatos localizador,
                             CatalogoDatos catalogoDatos,
                             LectorVentas lectorVentas,
                             LectorBloqueos lectorBloqueos,
                             LectorMantenimiento lectorMantenimiento,
                             ParametrosOperacion parametrosOperacion) {
        this.localizador = localizador;
        this.catalogoDatos = catalogoDatos;
        this.lectorVentas = lectorVentas;
        this.lectorBloqueos = lectorBloqueos;
        this.lectorMantenimiento = lectorMantenimiento;
        this.parametrosOperacion = parametrosOperacion;
    }

    /** Valores vigentes de la flota: un administrador puede cambiarlos en caliente. */
    private ParametrosFlota parametrosFlota() {
        return parametrosOperacion.flota();
    }

    /** Valores vigentes de los almacenes: un administrador puede cambiarlos en caliente. */
    private ParametrosAlmacen parametrosAlmacen() {
        return parametrosOperacion.almacen();
    }

    public EscenarioTurno cargar(ParametrosEjecucion parametros) {
        CatalogoDatos.ConjuntoDatos conjunto = catalogoDatos.buscarPorArchivoVentas(parametros.archivoVentas());

        LectorVentas.Resultado ventas = lectorVentas.leer(localizador.localizar(conjunto.archivoVentas()));
        numerarPedidos(ventas.pedidos());
        List<Pedido> pedidosDelMes = incorporarAdicionales(
                dividirEnEntregasParciales(ventas.pedidos()), parametros.pedidosAdicionalesSeguros());

        List<Bloqueo> bloqueosDelMes = new ArrayList<>();
        ResultadoCarga resumenBloqueos = new ResultadoCarga();
        if (conjunto.archivoBloqueos() != null) {
            LectorBloqueos.Resultado leidos = lectorBloqueos.leer(localizador.localizar(conjunto.archivoBloqueos()));
            bloqueosDelMes.addAll(leidos.bloqueos());
            resumenBloqueos = leidos.resumen();
        }
        incorporarBloqueosAdicionales(bloqueosDelMes, parametros.bloqueosAdicionalesSeguros());

        List<MantenimientoProgramado> mantenimientos = new ArrayList<>();
        ResultadoCarga resumenMantenimiento = new ResultadoCarga();
        if (conjunto.archivoMantenimiento() != null) {
            LectorMantenimiento.Resultado leidos =
                    lectorMantenimiento.leer(localizador.localizar(conjunto.archivoMantenimiento()));
            mantenimientos = leidos.mantenimientos();
            resumenMantenimiento = leidos.resumen();
        }

        int minutoInicio = (parametros.dia() - 1) * ConstantesPaqrap.MINUTOS_POR_DIA
                + parametros.horaInicio() * ConstantesPaqrap.MINUTOS_POR_HORA
                + parametros.minutoDeInicioEfectivo();
        int minutoFin = minutoInicio + parametros.ventanaHoras() * ConstantesPaqrap.MINUTOS_POR_HORA;

        List<Pedido> pedidosDelTurno = recortarAlTurno(
                pedidosDelMes, minutoInicio, minutoFin, parametros.maximoPedidos());
        int horizonteBloqueos = minutoFin + ConstantesPaqrap.MINUTOS_DURACION_TURNO;
        List<Bloqueo> bloqueosVigentes = bloqueosDelMes.stream()
                .filter(bloqueo -> bloqueo.getInicioMinuto() < horizonteBloqueos && bloqueo.getFinMinuto() > minutoInicio)
                .toList();

        List<Almacen> almacenes = construirAlmacenes();
        List<UnidadTransporte> flota = construirFlota(parametros, almacenes.get(0).getUbicacion());
        List<String> enMantenimiento = aplicarMantenimiento(
                flota, mantenimientos, conjunto.mes(), parametros.dia(), minutoInicio);
        List<Averia> averias = construirAverias(flota, parametros);

        log.info("Escenario {} dia {} [{}, {}): {} pedidos del turno de {} del mes, {} bloqueos vigentes, {} unidades en mantenimiento",
                conjunto.archivoVentas(), parametros.dia(), minutoInicio, minutoFin,
                pedidosDelTurno.size(), pedidosDelMes.size(), bloqueosVigentes.size(), enMantenimiento.size());

        return new EscenarioTurno(
                conjunto, parametros.dia(), minutoInicio, minutoFin,
                pedidosDelTurno, pedidosDelMes.size(),
                bloqueosVigentes, bloqueosDelMes.size(),
                almacenes, flota, enMantenimiento, averias,
                ventas.resumen(), resumenBloqueos, resumenMantenimiento);
    }

    public EscenarioCincoDias cargarCincoDias(ParametrosCincoDias parametros) {
        CatalogoDatos.ConjuntoDatos conjunto = catalogoDatos.buscarPorArchivoVentas(parametros.archivoVentas());

        LectorVentas.Resultado ventas = lectorVentas.leer(localizador.localizar(conjunto.archivoVentas()));
        numerarPedidos(ventas.pedidos());
        List<Pedido> pedidosDelMes = incorporarAdicionales(
                dividirEnEntregasParciales(ventas.pedidos()), parametros.pedidosAdicionalesSeguros());

        List<Bloqueo> bloqueosDelMes = new ArrayList<>();
        ResultadoCarga resumenBloqueos = new ResultadoCarga();
        if (conjunto.archivoBloqueos() != null) {
            LectorBloqueos.Resultado leidos = lectorBloqueos.leer(localizador.localizar(conjunto.archivoBloqueos()));
            bloqueosDelMes = leidos.bloqueos();
            resumenBloqueos = leidos.resumen();
        }

        List<MantenimientoProgramado> mantenimientos = new ArrayList<>();
        ResultadoCarga resumenMantenimiento = new ResultadoCarga();
        if (conjunto.archivoMantenimiento() != null) {
            LectorMantenimiento.Resultado leidos =
                    lectorMantenimiento.leer(localizador.localizar(conjunto.archivoMantenimiento()));
            mantenimientos = leidos.mantenimientos();
            resumenMantenimiento = leidos.resumen();
        }

        int minutoInicio = parametros.minutoInicio();
        int minutoFin = parametros.minutoFin();

        List<Pedido> pedidosCincoDias = pedidosDelMes.stream()
                .filter(pedido -> pedido.getMinutoSimulacion() >= minutoInicio && pedido.getMinutoSimulacion() < minutoFin)
                .toList();

        int horizonteBloqueos5D = minutoFin + ConstantesPaqrap.MINUTOS_DURACION_TURNO;
        List<Bloqueo> bloqueosVigentes = bloqueosDelMes.stream()
                .filter(bloqueo -> bloqueo.getInicioMinuto() < horizonteBloqueos5D && bloqueo.getFinMinuto() > minutoInicio)
                .toList();

        List<Almacen> almacenes = construirAlmacenes();
        List<UnidadTransporte> flota = construirFlota(
                parametros.cantidadAutos(), parametros.cantidadMotos(), parametros.cantidadBicicletas(),
                almacenes.get(0).getUbicacion());

        Set<String> unidadesMantenimiento = new LinkedHashSet<>();
        for (int dia = parametros.diaInicio(); dia <= parametros.diaFin(); dia++) {
            for (MantenimientoProgramado registro : mantenimientos) {
                if (registro.fecha().getDayOfMonth() == dia
                        && registro.fecha().getMonthValue() % 2 == conjunto.mes() % 2) {
                    unidadesMantenimiento.add(registro.codigoUnidad());
                }
            }
        }

        List<Averia> averias = construirAverias5D(flota, parametros);

        log.info("Escenario 5D {} dias [{}, {}] [{}, {}): {} pedidos en 5 dias de {} del mes, {} bloqueos vigentes",
                conjunto.archivoVentas(), parametros.diaInicio(), parametros.diaFin(), minutoInicio, minutoFin,
                pedidosCincoDias.size(), pedidosDelMes.size(), bloqueosVigentes.size());

        EscenarioTurno escenario = new EscenarioTurno(
                conjunto, parametros.diaInicio(), minutoInicio, minutoFin,
                pedidosCincoDias, pedidosDelMes.size(),
                bloqueosVigentes, bloqueosDelMes.size(),
                almacenes, flota, new ArrayList<>(unidadesMantenimiento), averias,
                ventas.resumen(), resumenBloqueos, resumenMantenimiento);

        return new EscenarioCincoDias(escenario, mantenimientos, bloqueosDelMes);
    }

    /**
     * Carga el escenario para la simulacion continua hasta el colapso.
     * Los pedidos y eventos se consideran desde el dia de inicio en adelante.
     */
    public EscenarioColapso cargarColapso(ParametrosColapso parametros) {
        CatalogoDatos.ConjuntoDatos conjunto = catalogoDatos.buscarPorArchivoVentas(parametros.archivoVentas());

        LectorVentas.Resultado ventas = lectorVentas.leer(localizador.localizar(conjunto.archivoVentas()));
        numerarPedidos(ventas.pedidos());
        List<Pedido> pedidosDelMes = incorporarAdicionales(
                dividirEnEntregasParciales(ventas.pedidos()), parametros.pedidosAdicionalesSeguros());

        List<Bloqueo> bloqueosDelMes = new ArrayList<>();
        ResultadoCarga resumenBloqueos = new ResultadoCarga();
        if (conjunto.archivoBloqueos() != null) {
            LectorBloqueos.Resultado leidos = lectorBloqueos.leer(localizador.localizar(conjunto.archivoBloqueos()));
            bloqueosDelMes = leidos.bloqueos();
            resumenBloqueos = leidos.resumen();
        }

        List<MantenimientoProgramado> mantenimientos = new ArrayList<>();
        ResultadoCarga resumenMantenimiento = new ResultadoCarga();
        if (conjunto.archivoMantenimiento() != null) {
            LectorMantenimiento.Resultado leidos =
                    lectorMantenimiento.leer(localizador.localizar(conjunto.archivoMantenimiento()));
            mantenimientos = leidos.mantenimientos();
            resumenMantenimiento = leidos.resumen();
        }

        int minutoInicio = parametros.minutoInicio();
        int minutoFin = 31 * ConstantesPaqrap.MINUTOS_POR_DIA;

        List<Pedido> pedidosDesdeInicio = pedidosDelMes.stream()
                .filter(pedido -> pedido.getMinutoSimulacion() >= minutoInicio)
                .toList();

        List<Bloqueo> bloqueosVigentes = bloqueosDelMes.stream()
                .filter(bloqueo -> bloqueo.getFinMinuto() > minutoInicio)
                .toList();

        List<Almacen> almacenes = construirAlmacenes();
        List<UnidadTransporte> flota = construirFlota(
                parametros.cantidadAutos(), parametros.cantidadMotos(), parametros.cantidadBicicletas(),
                almacenes.get(0).getUbicacion());

        Set<String> unidadesMantenimiento = new LinkedHashSet<>();
        for (int dia = parametros.diaInicio(); dia <= 31; dia++) {
            for (MantenimientoProgramado registro : mantenimientos) {
                if (registro.fecha().getDayOfMonth() == dia
                        && registro.fecha().getMonthValue() % 2 == conjunto.mes() % 2) {
                    unidadesMantenimiento.add(registro.codigoUnidad());
                }
            }
        }

        List<Averia> averias = construirAveriasColapso(flota, parametros);

        log.info("Escenario Colapso {} desde dia {} (minuto {}): {} pedidos por procesar de {} del mes",
                conjunto.archivoVentas(), parametros.diaInicio(), minutoInicio,
                pedidosDesdeInicio.size(), pedidosDelMes.size());

        EscenarioTurno escenario = new EscenarioTurno(
                conjunto, parametros.diaInicio(), minutoInicio, minutoFin,
                pedidosDesdeInicio, pedidosDelMes.size(),
                bloqueosVigentes, bloqueosDelMes.size(),
                almacenes, flota, new ArrayList<>(unidadesMantenimiento), averias,
                ventas.resumen(), resumenBloqueos, resumenMantenimiento);

        return new EscenarioColapso(escenario, mantenimientos, bloqueosDelMes);
    }

    public List<Averia> construirAveriasColapso(List<UnidadTransporte> flota, ParametrosColapso parametros) {
        List<Averia> averias = new ArrayList<>();
        for (ParametrosCincoDias.AveriaSolicitada5D solicitada : parametros.averiasSeguras()) {
            UnidadTransporte unidad = flota.stream()
                    .filter(candidata -> candidata.getCodigo().equalsIgnoreCase(solicitada.codigoUnidad()))
                    .findFirst()
                    .orElseThrow(() -> new CargaArchivoException(
                            "La unidad " + solicitada.codigoUnidad() + " no pertenece a la flota configurada"));
            averias.add(new Averia(unidad, TipoAveria.valueOf(solicitada.tipo()), solicitada.calcularMinutoSimulacion()));
        }
        return averias;
    }

    /**
     * Entregas parciales (Q&A del cliente): un pedido que no cabe en la unidad
     * mas grande se divide en partes que si caben, lo mas parejas posible, con
     * el mismo cliente, destino, registro y plazo. Cada parte se entrega por
     * separado (1 h por entrega parcial) y conserva el codigo con un sufijo
     * /1, /2... para que se reconozca el pedido original.
     */
    private List<Pedido> dividirEnEntregasParciales(List<Pedido> pedidos) {
        int capacidadMaxima = Math.max(parametrosFlota().capacidadAuto(),
                Math.max(parametrosFlota().capacidadMoto(), parametrosFlota().capacidadBicicleta()));
        List<Pedido> resultado = new ArrayList<>(pedidos.size());
        int divididos = 0;
        for (Pedido pedido : pedidos) {
            int cantidad = pedido.getCantidadProducto();
            if (cantidad <= capacidadMaxima) {
                resultado.add(pedido);
                continue;
            }
            int partes = (cantidad + capacidadMaxima - 1) / capacidadMaxima;
            int base = cantidad / partes;
            int resto = cantidad % partes;
            for (int i = 0; i < partes; i++) {
                Pedido parte = new Pedido(pedido.getClienteId(), pedido.getUbicacion(),
                        base + (i < resto ? 1 : 0), pedido.getPlazoHoras(), pedido.getMinutoSimulacion());
                parte.setCodigo(pedido.getCodigo() + "/" + (i + 1));
                resultado.add(parte);
            }
            divididos++;
        }
        if (divididos > 0) {
            log.info("{} pedido(s) superan la capacidad de la unidad mas grande ({}) y se entregan en partes",
                    divididos, capacidadMaxima);
        }
        return resultado;
    }

    /** Los pedidos reciben un correlativo P-#### en el orden del archivo. */
    private void numerarPedidos(List<Pedido> pedidos) {
        for (int i = 0; i < pedidos.size(); i++) {
            pedidos.get(i).setCodigo(String.format("P-%04d", i + 1));
        }
    }

    /**
     * Suma al mes los pedidos que el usuario registro (RF-01, RF-54). Reciben
     * el correlativo M-#### para distinguirlos de los del archivo, y la lista
     * se reordena por instante de llegada, como el propio archivo de ventas.
     */
    private List<Pedido> incorporarAdicionales(List<Pedido> delArchivo, List<PedidoAdicional> adicionales) {
        if (adicionales.isEmpty()) {
            return delArchivo;
        }
        int capacidadMaxima = Math.max(parametrosFlota().capacidadAuto(),
                Math.max(parametrosFlota().capacidadMoto(), parametrosFlota().capacidadBicicleta()));
        List<Pedido> combinados = new ArrayList<>(delArchivo);
        for (int i = 0; i < adicionales.size(); i++) {
            PedidoAdicional adicional = adicionales.get(i);
            validarAdicional(adicional, i + 1, capacidadMaxima);
            Pedido pedido = new Pedido(adicional.clienteNormalizado(),
                    new Nodo(adicional.posX(), adicional.posY()),
                    adicional.cantidadProducto(), adicional.plazoHoras(), adicional.minutoSimulacion());
            pedido.setCodigo(String.format("M-%04d", i + 1));
            combinados.addAll(dividirEnEntregasParciales(List.of(pedido)));
        }
        combinados.sort(Comparator.comparingInt(Pedido::getMinutoSimulacion));
        log.info("Se incorporaron {} pedidos registrados por el usuario", adicionales.size());
        return combinados;
    }

    private void validarAdicional(PedidoAdicional adicional, int posicion, int capacidadMaxima) {
        boolean plazoValido = adicional.plazoHoras() != null && Arrays.stream(ConstantesPaqrap.PLAZOS_HORAS_VALIDOS)
                .anyMatch(plazo -> plazo == adicional.plazoHoras());
        if (!plazoValido) {
            throw new PedidoInvalidoException("Pedido registrado " + posicion + ": el plazo debe ser 36 h (regular) "
                    + "o 4, 8, 12 o 18 h (priorizado)");
        }
    }

    private List<Pedido> recortarAlTurno(List<Pedido> pedidos, int minutoInicio, int minutoFin, int maximo) {
        List<Pedido> delTurno = new ArrayList<>();
        // Los pedidos que el usuario registro entran siempre: el tope solo
        // acota los que vienen del archivo del mes.
        pedidos.stream()
                .filter(pedido -> esRegistradoPorUsuario(pedido)
                        && pedido.getMinutoSimulacion() >= minutoInicio && pedido.getMinutoSimulacion() < minutoFin)
                .forEach(delTurno::add);
        for (Pedido pedido : pedidos) {
            if (delTurno.size() >= maximo) {
                break;
            }
            if (!esRegistradoPorUsuario(pedido)
                    && pedido.getMinutoSimulacion() >= minutoInicio && pedido.getMinutoSimulacion() < minutoFin) {
                delTurno.add(pedido);
            }
        }
        delTurno.sort(Comparator.comparingInt(Pedido::getMinutoSimulacion));
        return delTurno;
    }

    private static boolean esRegistradoPorUsuario(Pedido pedido) {
        return pedido.getCodigo() != null && pedido.getCodigo().startsWith("M-");
    }

    public List<Almacen> construirAlmacenes() {
        return List.of(
                new Almacen("ALM-CENTRAL", TipoAlmacen.CENTRAL,
                        new Nodo(parametrosAlmacen().centralX(), parametrosAlmacen().centralY()),
                        parametrosAlmacen().stockMaximo()),
                new Almacen("ALM-NOROESTE", TipoAlmacen.INTERMEDIO,
                        new Nodo(parametrosAlmacen().noroesteX(), parametrosAlmacen().noroesteY()),
                        parametrosAlmacen().stockMaximo()),
                new Almacen("ALM-ESTE", TipoAlmacen.INTERMEDIO,
                        new Nodo(parametrosAlmacen().esteX(), parametrosAlmacen().esteY()),
                        parametrosAlmacen().stockMaximo()));
    }

    /**
     * Todas las unidades realizan su primera salida desde el almacen central
     * (STD 2.2). El tamano de la flota puede configurarse antes de iniciar la
     * ejecucion, pero permanece fijo mientras dura.
     */
    public List<UnidadTransporte> construirFlota(
            Integer cantidadAutos, Integer cantidadMotos, Integer cantidadBicicletas, Nodo almacenCentral) {
        int autos = cantidadAutos != null
                ? cantidadAutos : parametrosFlota().cantidadAutos();
        int motos = cantidadMotos != null
                ? cantidadMotos : parametrosFlota().cantidadMotos();
        int bicicletas = cantidadBicicletas != null
                ? cantidadBicicletas : parametrosFlota().cantidadBicicletas();

        List<UnidadTransporte> flota = new ArrayList<>(autos + motos + bicicletas);
        for (int i = 1; i <= autos; i++) {
            flota.add(new UnidadTransporte(String.format("TA%02d", i), TipoUnidad.AUTO, almacenCentral));
        }
        for (int i = 1; i <= motos; i++) {
            flota.add(new UnidadTransporte(String.format("TM%02d", i), TipoUnidad.MOTO, almacenCentral));
        }
        for (int i = 1; i <= bicicletas; i++) {
            flota.add(new UnidadTransporte(String.format("TB%02d", i), TipoUnidad.BICICLETA, almacenCentral));
        }
        return flota;
    }

    private List<UnidadTransporte> construirFlota(ParametrosEjecucion parametros, Nodo almacenCentral) {
        return construirFlota(
                parametros.cantidadAutos(), parametros.cantidadMotos(), parametros.cantidadBicicletas(), almacenCentral);
    }

    /**
     * Aplica el plan de mantenimiento preventivo, que cubre dos meses y se
     * repite cada dos: el mes solicitado se corresponde con el mes del plan
     * que tenga su misma paridad. La unidad programada queda inmovilizada
     * toda la jornada.
     */
    public List<String> aplicarMantenimiento(List<UnidadTransporte> flota,
                                             List<MantenimientoProgramado> plan,
                                             int mesSolicitado,
                                             int dia,
                                             int minutoInicio) {
        List<String> enMantenimiento = new ArrayList<>();
        int minutoFinDelDia = (dia * ConstantesPaqrap.MINUTOS_POR_DIA);

        for (MantenimientoProgramado registro : plan) {
            if (registro.fecha().getDayOfMonth() != dia) {
                continue;
            }
            if (registro.fecha().getMonthValue() % 2 != mesSolicitado % 2) {
                continue;
            }
            flota.stream()
                    .filter(unidad -> unidad.getCodigo().equals(registro.codigoUnidad()))
                    .forEach(unidad -> {
                        unidad.programarMantenimiento(Math.max(minutoFinDelDia, minutoInicio + 1));
                        enMantenimiento.add(unidad.getCodigo());
                    });
        }
        return enMantenimiento;
    }

    private List<Averia> construirAverias(List<UnidadTransporte> flota, ParametrosEjecucion parametros) {
        List<Averia> averias = new ArrayList<>();
        for (ParametrosEjecucion.AveriaSolicitada solicitada : parametros.averiasSeguras()) {
            UnidadTransporte unidad = flota.stream()
                    .filter(candidata -> candidata.getCodigo().equalsIgnoreCase(solicitada.codigoUnidad()))
                    .findFirst()
                    .orElseThrow(() -> new CargaArchivoException(
                            "La unidad " + solicitada.codigoUnidad() + " no pertenece a la flota configurada"));
            averias.add(new Averia(unidad, TipoAveria.valueOf(solicitada.tipo()), solicitada.minutoSimulacion()));
        }
        return averias;
    }

    private void incorporarBloqueosAdicionales(
            List<Bloqueo> bloqueosDelMes,
            List<ParametrosEjecucion.BloqueoSolicitado> adicionales) {
        if (adicionales == null || adicionales.isEmpty()) {
            return;
        }
        for (ParametrosEjecucion.BloqueoSolicitado adicional : adicionales) {
            if (adicional.nodos() == null || adicional.nodos().size() < 2
                    || adicional.finMinuto() <= adicional.inicioMinuto()) {
                continue;
            }
            List<Nodo> secuencia = new ArrayList<>();
            for (List<Integer> par : adicional.nodos()) {
                if (par != null && par.size() >= 2) {
                    int x = Math.max(0, Math.min(ConstantesPaqrap.ANCHO_RETICULA_KM, par.get(0)));
                    int y = Math.max(0, Math.min(ConstantesPaqrap.ALTO_RETICULA_KM, par.get(1)));
                    secuencia.add(new Nodo(x, y));
                }
            }
            if (secuencia.size() >= 2) {
                bloqueosDelMes.add(new Bloqueo(adicional.inicioMinuto(), adicional.finMinuto(), secuencia));
            }
        }
    }

    public List<Averia> construirAverias5D(List<UnidadTransporte> flota, ParametrosCincoDias parametros) {
        List<Averia> averias = new ArrayList<>();
        for (ParametrosCincoDias.AveriaSolicitada5D solicitada : parametros.averiasSeguras()) {
            UnidadTransporte unidad = flota.stream()
                    .filter(candidata -> candidata.getCodigo().equalsIgnoreCase(solicitada.codigoUnidad()))
                    .findFirst()
                    .orElseThrow(() -> new CargaArchivoException(
                            "La unidad " + solicitada.codigoUnidad() + " no pertenece a la flota configurada"));
            averias.add(new Averia(unidad, TipoAveria.valueOf(solicitada.tipo()), solicitada.calcularMinutoSimulacion()));
        }
        return averias;
    }
}
