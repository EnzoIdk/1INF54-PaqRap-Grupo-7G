package pe.edu.pucp.paqrap.experimentacion;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import pe.edu.pucp.paqrap.carga.LectorBloqueos;
import pe.edu.pucp.paqrap.carga.LectorMantenimiento;
import pe.edu.pucp.paqrap.carga.MantenimientoProgramado;
import pe.edu.pucp.paqrap.config.ConstantesPaqrap;
import pe.edu.pucp.paqrap.dto.ExperimentacionResponse;
import pe.edu.pucp.paqrap.dto.OperacionResponse;
import pe.edu.pucp.paqrap.enums.EstadoPedido;
import pe.edu.pucp.paqrap.enums.EstadoUnidad;
import pe.edu.pucp.paqrap.enums.TipoAlmacen;
import pe.edu.pucp.paqrap.enums.TipoUnidad;
import pe.edu.pucp.paqrap.model.Almacen;
import pe.edu.pucp.paqrap.model.Bloqueo;
import pe.edu.pucp.paqrap.model.Nodo;
import pe.edu.pucp.paqrap.model.ParadaRuta;
import pe.edu.pucp.paqrap.model.Pedido;
import pe.edu.pucp.paqrap.model.PlanRutas;
import pe.edu.pucp.paqrap.model.Ruta;
import pe.edu.pucp.paqrap.model.UnidadTransporte;
import pe.edu.pucp.paqrap.planificador.agaestw.PlanificadorAgaEsTw;
import pe.edu.pucp.paqrap.planificador.comun.ConstructorRutas;
import pe.edu.pucp.paqrap.planificador.comun.ContextoPlanificacion;
import pe.edu.pucp.paqrap.planificador.comun.EvaluadorCosto;
import pe.edu.pucp.paqrap.planificador.comun.GeneradorAleatorio;
import pe.edu.pucp.paqrap.planificador.comun.Grafo;
import pe.edu.pucp.paqrap.planificador.iaco.PlanificadorIACO;
import pe.edu.pucp.paqrap.repository.PedidoRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Operacion dia a dia (RF-44): una sola operacion, compartida por todos los
 * usuarios, que planifica los pedidos que los empleados registran en linea
 * con la hora del servidor (Lima). No usa archivos de ventas: solo los
 * bloqueos del mes y el plan de mantenimiento.
 *
 * <p>Cada vez que llegan pedidos (o vuelve una unidad, o cambian los
 * bloqueos) se replanifica <b>desde el minuto actual</b>, sin tocar el pasado:</p>
 * <ol>
 *   <li>Las rutas que ya salieron se conservan; las que aun no salen se
 *       cancelan y sus pedidos vuelven a planificarse.</li>
 *   <li>Desvio por prioridad: si llega un pedido priorizado (plazo menor a
 *       36 h) y una unidad en ruta lleva carga para pedidos menos urgentes,
 *       la unidad cambia de destino y lo atiende con la carga que lleva a
 *       bordo, siempre que llegue a tiempo y no haya una unidad libre que
 *       llegue antes. Los pedidos que deja pasan a otra unidad.</li>
 *   <li>El resto se planifica con el algoritmo elegido (I-ACO o AGA-ES-TW)
 *       con la flota tal como esta: cada unidad sale cuando vuelve.</li>
 * </ol>
 *
 * <p>Todo cambio de estado ocurre en un unico hilo, de modo que varios
 * empleados pueden registrar a la vez sin bloquearse: el registro se guarda
 * en la base de datos y se encola, y el hilo de la operacion lo incorpora.
 * Las consultas leen una instantanea inmutable.</p>
 */
@Service
public class OperacionDiaADia {

    private static final Logger log = LoggerFactory.getLogger(OperacionDiaADia.class);

    /** Hora oficial de la operacion, sin importar la zona del servidor. */
    public static final ZoneId ZONA_OPERACION = ZoneId.of("America/Lima");

    private static final long MILIS_ESPERA_REGISTRO = 1_500;
    private static final long SEGUNDOS_ENTRE_REVISIONES = 20;
    /** En una demostracion acelerada el reloj corre mas rapido: se revisa mas seguido para no saltarse entregas. */
    private static final long SEGUNDOS_ENTRE_REVISIONES_DEMOSTRACION = 2;
    public static final int ACELERACION_MAXIMA_DEMOSTRACION = 240;
    private static final long SEGUNDOS_ESPERA_MAXIMA = 90;
    private static final int MINUTOS_MAXIMOS_SIN_REPLANIFICAR = 10;
    /** Un pedido desvia una unidad solo si vence al menos una hora antes que la carga que esta lleva. */
    private static final int MARGEN_PRIORIDAD_MINUTOS = 60;
    private static final int PLAZO_REGULAR_HORAS = 36;
    private static final int HORIZONTE_BLOQUEOS_MINUTOS = 2 * ConstantesPaqrap.MINUTOS_POR_DIA;
    private static final int MINUTOS_HISTORIAL = ConstantesPaqrap.MINUTOS_POR_DIA;
    private static final int DIAS_RECUPERACION = 3;
    private static final int MAXIMO_CAMBIOS_REPORTADOS = 40;
    /** Ejecuciones sucesivas del algoritmo para programar los viajes siguientes de cada unidad. */
    private static final int MAXIMO_OLAS_PLANIFICADOR = 3;
    /** Tope de unidades de un solo pedido registrado en linea; se entrega en partes si excede la unidad. */
    public static final int CANTIDAD_MAXIMA_REGISTRO = 999;
    private static final Pattern PATRON_CLIENTE = Pattern.compile("c?-?(\\d{1,8})", Pattern.CASE_INSENSITIVE);
    /** Linea de un archivo de pedidos: el formato de ventas, con la marca de tiempo opcional. */
    private static final Pattern PATRON_LINEA = Pattern.compile(
            "^(?:\\d{1,2}d\\d{1,2}h\\d{1,2}m\\s*:)?\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*([cC]?-?\\d{1,8})"
                    + "\\s*,\\s*(\\d{1,4})\\s*,\\s*(\\d{1,3})\\s*$");

    private final PedidoRepository pedidoRepository;
    private final CargadorEscenario cargadorEscenario;
    private final CatalogoDatos catalogoDatos;
    private final LocalizadorArchivosDatos localizador;
    private final LectorBloqueos lectorBloqueos;
    private final LectorMantenimiento lectorMantenimiento;
    private final PlanificadorIACO planificadorIACO;
    private final PlanificadorAgaEsTw planificadorAgaEsTw;
    private final ConstructorRutas constructorRutas;
    private final EvaluadorCosto evaluadorCosto;
    private final GeneradorAleatorio generadorAleatorio;
    private final ServicioExperimentacion mapeador;

    // ----------------------------------------------------- estado (solo el hilo de la operacion lo modifica)
    private boolean iniciada;
    private YearMonth mesBase;
    private volatile LocalDateTime inicioMesBase;
    private int minutoInicioOperacion;
    private final Map<Long, Pedido> registrados = new LinkedHashMap<>();
    private final Map<Long, String> registradoPor = new HashMap<>();
    private final Map<Long, List<Pedido>> partesPorPedido = new HashMap<>();
    private final Map<Pedido, Long> pedidoDeParte = new IdentityHashMap<>();
    /** Cuantas porciones lleva cada parte dividida, para numerarlas sin repetir (R-0001/2.1, .2, .3...). */
    private final Map<String, Integer> porcionesPorParte = new HashMap<>();
    /** Capacidad de la unidad mas grande con la que se dividieron los pedidos en partes. */
    private int capacidadMaximaPartes;
    private List<Ruta> rutas = new ArrayList<>();
    private List<Pedido> sinAsignar = new ArrayList<>();
    private final Deque<OperacionResponse.CambioDestinoDto> cambios = new ArrayDeque<>();
    private String algoritmo = "IACO";
    private String nombreAlgoritmo = PlanificadorIACO.NOMBRE;
    private int minutoUltimaReplanificacion = -1;
    private long computoMsAcumulado;
    private String firmaBloqueos = "";
    private List<Bloqueo> bloqueosDelMes = List.of();
    private String archivoBloqueos;
    private String archivoMantenimiento;
    private List<MantenimientoProgramado> mantenimientos = List.of();
    private long version;

    // ----------------------------------------------------- concurrencia
    private record Entrante(Pedido pedido, String usuario) {
    }

    private final Queue<Entrante> entrantes = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean procesoProgramado = new AtomicBoolean();
    private final ScheduledExecutorService hilo = Executors.newSingleThreadScheduledExecutor(tarea -> {
        Thread hiloOperacion = new Thread(tarea, "operacion-dia-a-dia");
        hiloOperacion.setDaemon(true);
        return hiloOperacion;
    });
    private volatile OperacionResponse instantanea;
    private volatile boolean replanificando;
    /** Reloj de la operacion: el del servidor; las pruebas lo reemplazan para simular el paso del tiempo. */
    private volatile Clock reloj = Clock.system(ZONA_OPERACION);
    /** Veces que el reloj corre mas rapido que el real: 1 salvo durante una demostracion grabada. */
    private volatile double aceleracion = 1.0;
    private ScheduledFuture<?> revisionDemostracion;

    public OperacionDiaADia(PedidoRepository pedidoRepository,
                            CargadorEscenario cargadorEscenario,
                            CatalogoDatos catalogoDatos,
                            LocalizadorArchivosDatos localizador,
                            LectorBloqueos lectorBloqueos,
                            LectorMantenimiento lectorMantenimiento,
                            PlanificadorIACO planificadorIACO,
                            PlanificadorAgaEsTw planificadorAgaEsTw,
                            ConstructorRutas constructorRutas,
                            EvaluadorCosto evaluadorCosto,
                            GeneradorAleatorio generadorAleatorio,
                            ServicioExperimentacion mapeador) {
        this.pedidoRepository = pedidoRepository;
        this.cargadorEscenario = cargadorEscenario;
        this.catalogoDatos = catalogoDatos;
        this.localizador = localizador;
        this.lectorBloqueos = lectorBloqueos;
        this.lectorMantenimiento = lectorMantenimiento;
        this.planificadorIACO = planificadorIACO;
        this.planificadorAgaEsTw = planificadorAgaEsTw;
        this.constructorRutas = constructorRutas;
        this.evaluadorCosto = evaluadorCosto;
        this.generadorAleatorio = generadorAleatorio;
        this.mapeador = mapeador;
    }

    @PreDestroy
    void detener() {
        hilo.shutdownNow();
    }

    // ============================================================ API PUBLICA

    /**
     * Estado vigente; {@code null} si el visualizador ya tiene esa version
     * (asi solo descarga el plan cuando cambio).
     */
    public OperacionResponse estado(Long versionConocida) {
        asegurarIniciada();
        OperacionResponse actual = instantanea;
        if (versionConocida != null && versionConocida == actual.version()) {
            return null;
        }
        return actual.conHora(reloj.millis(), aceleracion);
    }

    /** Solo los pedidos registrados, para la pantalla de registro. */
    public OperacionResponse pedidos() {
        asegurarIniciada();
        return instantanea.soloPedidos().conHora(reloj.millis(), aceleracion);
    }

    /** Registra un pedido con la hora actual del servidor. */
    public OperacionResponse.PedidoOperacionDto registrar(String clienteId, int posX, int posY,
                                                         int cantidad, int plazoHoras, String usuario) {
        asegurarIniciada();
        Pedido guardado = guardarYEncolar(List.of(crearPedido(clienteId, posX, posY, cantidad, plazoHoras)), usuario).get(0);
        return aPedidoOperacionDto(guardado, List.of(), Map.of(), Map.of(), minutoActual(), usuario);
    }

    /**
     * Registra los pedidos de un archivo de texto, todos con la hora actual
     * del servidor. Cada linea sigue el formato de ventas
     * ({@code ##d##h##m:x,y,cId,cantidad,plazo}); la marca de tiempo es
     * opcional y se ignora, porque el pedido llega cuando se registra.
     */
    public OperacionResponse.ResultadoCargaPedidos registrarArchivo(String contenido, String usuario) {
        asegurarIniciada();
        List<Pedido> validos = new ArrayList<>();
        List<String> rechazos = new ArrayList<>();
        int leidas = 0;
        String[] lineas = contenido == null ? new String[0] : contenido.split("\\R");
        for (int i = 0; i < lineas.length; i++) {
            String linea = lineas[i].strip();
            if (linea.isEmpty() || linea.startsWith("#")) {
                continue;
            }
            leidas++;
            Matcher coincidencia = PATRON_LINEA.matcher(linea);
            if (!coincidencia.matches()) {
                rechazos.add("Línea " + (i + 1) + ": formato inválido («" + linea + "»). Use x,y,cIdCliente,cantidad,plazo");
                continue;
            }
            try {
                validos.add(crearPedido(coincidencia.group(3),
                        Integer.parseInt(coincidencia.group(1)), Integer.parseInt(coincidencia.group(2)),
                        Integer.parseInt(coincidencia.group(4)), Integer.parseInt(coincidencia.group(5))));
            } catch (ResponseStatusException e) {
                rechazos.add("Línea " + (i + 1) + ": " + e.getReason());
            }
        }
        if (validos.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Ninguna línea del archivo es un pedido válido"
                            + (rechazos.isEmpty() ? "." : ": " + rechazos.get(0)));
        }
        List<Pedido> guardados = guardarYEncolar(validos, usuario);
        return new OperacionResponse.ResultadoCargaPedidos(leidas, guardados.size(),
                guardados.stream().map(Pedido::getCodigo).toList(), rechazos);
    }

    /** Replanifica ya; si se indica, cambia antes el algoritmo (IACO o AGAESTW). */
    public OperacionResponse replanificarAhora(String algoritmoSolicitado) {
        asegurarIniciada();
        esperar(hilo.submit(() -> {
            if (algoritmoSolicitado != null && !algoritmoSolicitado.isBlank()) {
                algoritmo = "AGAESTW".equalsIgnoreCase(algoritmoSolicitado.strip()) ? "AGAESTW" : "IACO";
            }
            incorporarEntrantes();
            refrescarArchivosDelMes();
            replanificar(minutoActual());
        }));
        return estado(null);
    }

    /** Los bloqueos del mes cambiaron (se registro uno o se subio el archivo): se replanifica. */
    public void notificarCambioDeBloqueos() {
        if (instantanea == null) {
            return;
        }
        hilo.execute(() -> ejecutarSeguro(() -> {
            refrescarArchivosDelMes();
            replanificar(minutoActual());
        }));
    }

    /**
     * Cambiaron los parametros de la flota o de los almacenes (Configuracion):
     * la operacion se replanifica ya con los valores nuevos, sin esperar al
     * proximo pedido. Si cambio la capacidad de la unidad mas grande, las
     * partes que aun no salieron del almacen se vuelven a dividir.
     */
    public void notificarCambioDeParametros() {
        if (instantanea == null) {
            return;
        }
        hilo.execute(() -> ejecutarSeguro(() -> {
            incorporarEntrantes();
            int minuto = minutoActual();
            redividirPartesPendientes(minuto);
            replanificar(minuto);
        }));
    }

    /**
     * Deja la operacion limpia: borra los pedidos registrados en linea y el
     * plan. Es lo que se hace antes de empezar a usar el sistema (la tabla de
     * pedidos no debe tener datos historicos ni proyectados).
     */
    public OperacionResponse reiniciar() {
        asegurarIniciada();
        esperar(hilo.submit(() -> {
            entrantes.clear();
            pedidoRepository.deleteAllInBatch();
            registrados.clear();
            registradoPor.clear();
            partesPorPedido.clear();
            pedidoDeParte.clear();
            porcionesPorParte.clear();
            capacidadMaximaPartes = capacidadMaximaFlota();
            rutas = new ArrayList<>();
            sinAsignar = new ArrayList<>();
            cambios.clear();
            fijarMesBase(ahora());
            minutoInicioOperacion = minutoActual();
            minutoUltimaReplanificacion = -1;
            computoMsAcumulado = 0;
            refrescarArchivosDelMes();
            log.info("Operacion dia a dia reiniciada: sin pedidos ni rutas");
            publicar();
        }));
        return estado(null);
    }

    /**
     * Demostracion grabada (videos del curso): deja la operacion limpia y hace
     * que su reloj arranque en la hora actual pero avance {@code factor} veces
     * mas rapido, para mostrar en pocos minutos lo que en la realidad toma
     * horas. Todo lo demas (registro, replanificacion, desvio por prioridad)
     * funciona igual. Afecta a todos los usuarios hasta que se termina.
     */
    public OperacionResponse iniciarDemostracion(int factor) {
        if (factor < 2 || factor > ACELERACION_MAXIMA_DEMOSTRACION) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La aceleración debe estar entre 2 y " + ACELERACION_MAXIMA_DEMOSTRACION);
        }
        asegurarIniciada();
        esperar(hilo.submit(() -> {
            reloj = new RelojAcelerado(Instant.now(), factor, ZONA_OPERACION);
            aceleracion = factor;
            if (revisionDemostracion == null) {
                revisionDemostracion = hilo.scheduleWithFixedDelay(() -> ejecutarSeguro(this::revisar),
                        SEGUNDOS_ENTRE_REVISIONES_DEMOSTRACION, SEGUNDOS_ENTRE_REVISIONES_DEMOSTRACION, TimeUnit.SECONDS);
            }
            log.info("Operacion dia a dia: demostracion acelerada x{}", factor);
        }));
        return reiniciar();
    }

    /** Termina la demostracion: vuelve la hora real y deja la operacion limpia. */
    public OperacionResponse terminarDemostracion() {
        asegurarIniciada();
        esperar(hilo.submit(() -> {
            if (revisionDemostracion != null) {
                revisionDemostracion.cancel(false);
                revisionDemostracion = null;
            }
            reloj = Clock.system(ZONA_OPERACION);
            aceleracion = 1.0;
            log.info("Operacion dia a dia: fin de la demostracion, vuelve la hora real");
        }));
        return reiniciar();
    }

    // ============================================================ REGISTRO

    private Pedido crearPedido(String clienteId, int posX, int posY, int cantidad, int plazoHoras) {
        String cliente = clienteId == null ? "" : clienteId.strip();
        Matcher coincidencia = PATRON_CLIENTE.matcher(cliente);
        if (!coincidencia.matches()) {
            throw invalido("el cliente debe tener la forma c1234 («" + cliente + "»)");
        }
        if (posX < 0 || posX > ConstantesPaqrap.ANCHO_RETICULA_KM || posY < 0 || posY > ConstantesPaqrap.ALTO_RETICULA_KM) {
            throw invalido("la ubicación (" + posX + "," + posY + ") está fuera de la ciudad (0-"
                    + ConstantesPaqrap.ANCHO_RETICULA_KM + ", 0-" + ConstantesPaqrap.ALTO_RETICULA_KM + ")");
        }
        if (cantidad < 1 || cantidad > CANTIDAD_MAXIMA_REGISTRO) {
            throw invalido("la cantidad debe estar entre 1 y " + CANTIDAD_MAXIMA_REGISTRO);
        }
        if (Arrays.stream(ConstantesPaqrap.PLAZOS_HORAS_VALIDOS).noneMatch(plazo -> plazo == plazoHoras)) {
            throw invalido("el plazo debe ser 36 h (regular) o 4, 8, 12 o 18 h (priorizado)");
        }
        String normalizado = "c" + coincidencia.group(1);
        return new Pedido(normalizado.toLowerCase(Locale.ROOT), new Nodo(posX, posY), cantidad, plazoHoras, 0);
    }

    private static ResponseStatusException invalido(String motivo) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pedido inválido: " + motivo);
    }

    /** Guarda con la hora del servidor y deja el pedido en cola para el hilo de la operacion. */
    private List<Pedido> guardarYEncolar(List<Pedido> pedidos, String usuario) {
        LocalDateTime ahora = ahora();
        int minuto = minutoDe(ahora);
        List<Pedido> conHora = new ArrayList<>(pedidos.size());
        for (Pedido pedido : pedidos) {
            Pedido fechado = new Pedido(pedido.getClienteId(), pedido.getUbicacion(),
                    pedido.getCantidadProducto(), pedido.getPlazoHoras(), minuto);
            fechado.setRegistradoEn(ahora);
            conHora.add(fechado);
        }
        List<Pedido> guardados = pedidoRepository.saveAll(conHora);
        for (Pedido guardado : guardados) {
            guardado.setCodigo(codigoDe(guardado));
            entrantes.add(new Entrante(guardado, usuario));
        }
        log.info("{} pedido(s) registrado(s) en linea por {}: {}", guardados.size(), usuario,
                guardados.stream().map(Pedido::getCodigo).toList());
        programarProceso();
        return guardados;
    }

    private static String codigoDe(Pedido pedido) {
        return String.format("R-%04d", pedido.getId());
    }

    // ============================================================ HILO DE LA OPERACION

    private void asegurarIniciada() {
        if (instantanea == null) {
            esperar(hilo.submit(this::iniciar));
        }
    }

    private void esperar(Future<?> tarea) {
        try {
            tarea.get(SEGUNDOS_ESPERA_MAXIMA, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Operación interrumpida");
        } catch (TimeoutException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "La operación día a día está ocupada replanificando; intente en unos segundos");
        } catch (ExecutionException e) {
            Throwable causa = e.getCause();
            if (causa instanceof RuntimeException tiempoEjecucion) {
                throw tiempoEjecucion;
            }
            throw new IllegalStateException(causa);
        }
    }

    private void ejecutarSeguro(Runnable tarea) {
        try {
            tarea.run();
        } catch (RuntimeException e) {
            log.error("Error en la operacion dia a dia", e);
            replanificando = false;
        }
    }

    private void programarProceso() {
        if (procesoProgramado.compareAndSet(false, true)) {
            hilo.schedule(() -> ejecutarSeguro(() -> {
                procesoProgramado.set(false);
                if (incorporarEntrantes()) {
                    publicar();
                    replanificar(minutoActual());
                }
            }), MILIS_ESPERA_REGISTRO, TimeUnit.MILLISECONDS);
        }
    }

    private void iniciar() {
        if (iniciada) {
            return;
        }
        LocalDateTime ahora = ahora();
        fijarMesBase(ahora);
        // Tras un reinicio del servidor se recuperan los pedidos aun no entregados.
        List<Pedido> recuperados = pedidoRepository.findByEstadoNotAndRegistradoEnGreaterThanEqualOrderByRegistradoEnAsc(
                EstadoPedido.ENTREGADO, ahora.minusDays(DIAS_RECUPERACION));
        if (!recuperados.isEmpty() && recuperados.get(0).getRegistradoEn().isBefore(inicioMesBase)) {
            fijarMesBase(recuperados.get(0).getRegistradoEn());
        }
        minutoInicioOperacion = minutoDe(ahora);
        capacidadMaximaPartes = capacidadMaximaFlota();
        for (Pedido recuperado : recuperados) {
            recuperado.setMinutoSimulacion(minutoDe(recuperado.getRegistradoEn()));
            recuperado.setCodigo(codigoDe(recuperado));
            incorporar(recuperado, null);
            minutoInicioOperacion = Math.min(minutoInicioOperacion, recuperado.getMinutoSimulacion());
        }
        iniciada = true;
        refrescarArchivosDelMes();
        log.info("Operacion dia a dia iniciada en {} con {} pedido(s) recuperados", mesBase, recuperados.size());
        if (registrados.isEmpty()) {
            publicar();
        } else {
            replanificar(minutoActual());
        }
        hilo.scheduleWithFixedDelay(() -> ejecutarSeguro(this::revisar),
                SEGUNDOS_ENTRE_REVISIONES, SEGUNDOS_ENTRE_REVISIONES, TimeUnit.SECONDS);
    }

    private boolean incorporarEntrantes() {
        boolean hubo = false;
        Entrante entrante;
        while ((entrante = entrantes.poll()) != null) {
            Pedido pedido = entrante.pedido();
            // El minuto se fijo al registrar, con el mes base de ese momento.
            incorporar(pedido, entrante.usuario());
            hubo = true;
        }
        return hubo;
    }

    private void incorporar(Pedido pedido, String usuario) {
        Long id = pedido.getId();
        if (pedido.getCodigo() == null) {
            pedido.setCodigo(codigoDe(pedido));
        }
        List<Pedido> partes = new ArrayList<>(cargadorEscenario.dividirEnEntregasParciales(List.of(pedido)));
        registrados.put(id, pedido);
        if (usuario != null) {
            registradoPor.put(id, usuario);
        }
        partesPorPedido.put(id, partes);
        partes.forEach(parte -> pedidoDeParte.put(parte, id));
        sinAsignar.addAll(partes);
    }

    private int capacidadMaximaFlota() {
        return Arrays.stream(TipoUnidad.values()).mapToInt(evaluadorCosto::obtenerCapacidad).max().orElse(1);
    }

    /**
     * Con otra capacidad maxima, las partes que aun no salieron del almacen se
     * vuelven a dividir en partes iguales: si crecio, el pedido se entrega en
     * menos viajes; si bajo, ninguna parte queda mas grande que la unidad mas
     * grande. Lo que ya va en camino o se entrego no cambia. Las rutas que aun
     * no salen se descartan aqui; replanificar las rehace.
     */
    private void redividirPartesPendientes(int minuto) {
        int capacidad = capacidadMaximaFlota();
        if (capacidad == capacidadMaximaPartes) {
            return;
        }
        int anterior = capacidadMaximaPartes;
        capacidadMaximaPartes = capacidad;
        Set<Pedido> enCamino = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Ruta> conservadas = new ArrayList<>();
        for (Ruta ruta : rutas) {
            if (ruta.getMinutoSalidaAlmacen() > minuto && !ruta.isInterrumpidaPorAveria()) {
                continue;
            }
            conservadas.add(ruta);
            enCamino.addAll(ruta.getPedidosAsignados());
        }
        List<Pedido> pendientes = new ArrayList<>();
        int redivididos = 0;
        for (Map.Entry<Long, List<Pedido>> entrada : partesPorPedido.entrySet()) {
            Pedido original = registrados.get(entrada.getKey());
            if (original == null || original.getEstado() == EstadoPedido.ENTREGADO) {
                continue;
            }
            List<Pedido> partes = entrada.getValue();
            List<Pedido> movibles = partes.stream().filter(parte -> !enCamino.contains(parte)).toList();
            if (movibles.isEmpty()) {
                continue;
            }
            int cantidad = movibles.stream().mapToInt(Pedido::getCantidadProducto).sum();
            int cuantas = (cantidad + capacidad - 1) / capacidad;
            boolean excede = movibles.stream().anyMatch(parte -> parte.getCantidadProducto() > capacidad);
            if (!excede && movibles.size() <= cuantas) {
                pendientes.addAll(movibles);
                continue;
            }
            // Numeracion a continuacion de las partes ya en camino: los codigos no se repiten.
            int siguiente = partes.stream().filter(enCamino::contains)
                    .mapToInt(OperacionDiaADia::numeroDeParte).max().orElse(0) + 1;
            List<Pedido> nuevas = new ArrayList<>(cuantas);
            for (int i = 0; i < cuantas; i++) {
                Pedido parte = new Pedido(original.getClienteId(), original.getUbicacion(),
                        cantidad / cuantas + (i < cantidad % cuantas ? 1 : 0),
                        original.getPlazoHoras(), original.getMinutoSimulacion());
                parte.setCodigo(original.getCodigo() + "/" + (siguiente + i));
                nuevas.add(parte);
                pedidoDeParte.put(parte, entrada.getKey());
            }
            movibles.forEach(pedidoDeParte::remove);
            partes.removeIf(parte -> !enCamino.contains(parte));
            partes.addAll(nuevas);
            pendientes.addAll(nuevas);
            redivididos++;
        }
        rutas = conservadas;
        sinAsignar = pendientes;
        log.info("Operacion dia a dia: la unidad mas grande pasa de {} a {}; {} pedido(s) pendientes divididos de nuevo",
                anterior, capacidad, redivididos);
    }

    /** Numero de parte de un codigo R-0001/3 o R-0001/3.2; 0 si el pedido no estaba dividido. */
    private static int numeroDeParte(Pedido parte) {
        String codigo = parte.getCodigo();
        int barra = codigo == null ? -1 : codigo.indexOf('/');
        if (barra < 0) {
            return 0;
        }
        int punto = codigo.indexOf('.', barra);
        try {
            return Integer.parseInt(punto < 0 ? codigo.substring(barra + 1) : codigo.substring(barra + 1, punto));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Revision periodica: entregas cumplidas, unidades que vuelven y bloqueos nuevos. */
    private void revisar() {
        int minuto = minutoActual();
        boolean entregas = marcarEntregados(minuto);
        String firma = firmaArchivoBloqueos();
        boolean bloqueosCambiaron = !firma.equals(firmaBloqueos);
        boolean unidadLiberada = rutas.stream()
                .anyMatch(ruta -> ruta.getMinutoFin() > minutoUltimaReplanificacion && ruta.getMinutoFin() <= minuto);
        boolean hayPendientes = !sinAsignar.isEmpty();
        if (bloqueosCambiaron) {
            refrescarArchivosDelMes();
        }
        if (bloqueosCambiaron || (hayPendientes && (unidadLiberada
                || minuto - minutoUltimaReplanificacion >= MINUTOS_MAXIMOS_SIN_REPLANIFICAR))) {
            replanificar(minuto);
            return;
        }
        if (cambioDeMes(minuto) || entregas) {
            publicar();
        }
    }

    /**
     * Al cambiar de mes, si no queda trabajo en curso, la operacion pasa a
     * contar los minutos desde el nuevo mes (y a usar sus bloqueos).
     */
    private boolean cambioDeMes(int minuto) {
        YearMonth vigente = YearMonth.from(ahora());
        if (vigente.equals(mesBase) || !sinAsignar.isEmpty()
                || rutas.stream().anyMatch(ruta -> ruta.getMinutoFin() > minuto)) {
            return false;
        }
        rutas = new ArrayList<>();
        registrados.values().removeIf(pedido -> pedido.getEstado() == EstadoPedido.ENTREGADO);
        partesPorPedido.keySet().retainAll(registrados.keySet());
        pedidoDeParte.values().retainAll(registrados.keySet());
        cambios.clear();
        fijarMesBase(ahora());
        minutoInicioOperacion = minutoActual();
        minutoUltimaReplanificacion = -1;
        refrescarArchivosDelMes();
        log.info("Operacion dia a dia: nuevo mes {}", mesBase);
        return true;
    }

    // ============================================================ REPLANIFICACION

    private void replanificar(int minuto) {
        replanificando = true;
        long inicio = System.currentTimeMillis();
        try {
            depurarHistorial(minuto);
            List<Pedido> porPlanificar = new ArrayList<>(sinAsignar);
            List<Ruta> conservadas = new ArrayList<>();
            int canceladas = 0;
            for (Ruta ruta : rutas) {
                if (ruta.getMinutoSalidaAlmacen() > minuto && !ruta.isInterrumpidaPorAveria()) {
                    porPlanificar.addAll(ruta.getPedidosAsignados());
                    canceladas++;
                } else {
                    conservadas.add(ruta);
                }
            }

            List<Almacen> almacenes = cargadorEscenario.construirAlmacenes();
            Almacen central = almacenCentral(almacenes);
            List<Bloqueo> bloqueos = bloqueosVigentes(minuto);
            Grafo grafo = ContextoPlanificacion.crear(List.of(), List.of(), almacenes, bloqueos, minuto).grafo();

            List<Pedido> restantes = desviarPorPrioridad(minuto, conservadas, porPlanificar,
                    flotaEn(minuto, conservadas, central), grafo, almacenes);

            List<Ruta> nuevas = new ArrayList<>();
            List<Pedido> noAsignados = planificarEnOlas(minuto, restantes, conservadas, nuevas,
                    central, almacenes, bloqueos);
            if (!noAsignados.isEmpty()) {
                noAsignados = programarEntregasRestantes(minuto, noAsignados, conservadas, nuevas,
                        central, almacenes, grafo);
            }

            List<Ruta> todas = new ArrayList<>(conservadas);
            todas.addAll(nuevas);
            rutas = todas;
            sinAsignar = new ArrayList<>(noAsignados);
            asegurarCobertura(minuto);
            minutoUltimaReplanificacion = minuto;
            log.info("Operacion dia a dia replanificada en el minuto {} con {}: {} ruta(s) conservadas, {} cancelada(s), "
                            + "{} nueva(s), {} pedido(s) sin unidad",
                    minuto, nombreAlgoritmo, conservadas.size(), canceladas, nuevas.size(), sinAsignar.size());
        } finally {
            computoMsAcumulado += System.currentTimeMillis() - inicio;
            replanificando = false;
        }
        publicar();
    }

    /**
     * El algoritmo asigna a lo sumo un viaje por unidad. Si quedan pedidos,
     * se vuelve a ejecutar con las unidades ocupadas hasta que regresan: asi
     * cada pedido queda programado en el siguiente viaje posible.
     */
    private List<Pedido> planificarEnOlas(int minuto, List<Pedido> restantes, List<Ruta> conservadas,
                                          List<Ruta> nuevas, Almacen central, List<Almacen> almacenes,
                                          List<Bloqueo> bloqueos) {
        List<Pedido> pendientes = restantes;
        for (int ola = 0; ola < MAXIMO_OLAS_PLANIFICADOR && !pendientes.isEmpty(); ola++) {
            List<Ruta> vigentes = new ArrayList<>(conservadas);
            vigentes.addAll(nuevas);
            ContextoPlanificacion contexto = ContextoPlanificacion.crear(
                    pendientes, flotaEn(minuto, vigentes, central), almacenes, bloqueos, List.of(), minuto);
            long semilla = generadorAleatorio.getSemillaPorDefecto() + minuto + ola;
            PlanRutas plan = "AGAESTW".equals(algoritmo)
                    ? planificadorAgaEsTw.ejecutar(contexto, semilla)
                    : planificadorIACO.ejecutar(contexto, semilla);
            nombreAlgoritmo = plan.getAlgoritmo() != null ? plan.getAlgoritmo() : nombreAlgoritmo;
            if (plan.getRutasConCarga().isEmpty()) {
                break;
            }
            nuevas.addAll(plan.getRutasConCarga());
            pendientes = new ArrayList<>(plan.getPedidosNoAsignados());
        }
        return pendientes;
    }

    /**
     * Lo que el algoritmo no asigna (no hay unidad que llegue a tiempo, o
     * faltan viajes) igual se entrega: en orden de plazo, cada pedido va en el
     * viaje de la unidad con capacidad que antes pueda llegar, junto con los
     * demas pedidos del mismo destino que quepan. Si ninguna unidad que lo
     * lleve completo llega a tiempo, va la que llegue antes aunque sea mas
     * chica y el pedido se divide a su capacidad: asi las motos y bicicletas
     * libres atienden lo urgente mientras los autos estan de viaje. Si llega
     * tarde queda registrado como entrega fuera de plazo; un pedido nunca se
     * abandona.
     */
    private List<Pedido> programarEntregasRestantes(int minuto, List<Pedido> pendientes, List<Ruta> conservadas,
                                                    List<Ruta> nuevas, Almacen central, List<Almacen> almacenes,
                                                    Grafo grafo) {
        List<Ruta> vigentes = new ArrayList<>(conservadas);
        vigentes.addAll(nuevas);
        List<UnidadTransporte> flota = flotaEn(minuto, vigentes, central).stream()
                .filter(unidad -> unidad.estaOperativa(minuto))
                .toList();
        Map<String, Integer> libreDesde = new HashMap<>();
        Map<String, Almacen> almacenDe = new HashMap<>();
        for (UnidadTransporte unidad : flota) {
            libreDesde.put(unidad.getCodigo(), Math.max(minuto, unidad.getMinutoLibreDesde()));
            almacenDe.put(unidad.getCodigo(), almacenEn(unidad.getUbicacion(), almacenes, central, grafo));
        }
        List<Pedido> cola = new ArrayList<>(pendientes);
        cola.sort(Comparator.comparingInt(Pedido::getMinutoLimiteEntrega));
        List<Pedido> sinUnidad = new ArrayList<>();
        int programadas = 0;
        int entregas = 0;
        while (!cola.isEmpty()) {
            Pedido pedido = cola.remove(0);
            UnidadTransporte completa = null;
            double llegadaCompleta = Double.MAX_VALUE;
            UnidadTransporte primera = null;
            double llegadaPrimera = Double.MAX_VALUE;
            for (UnidadTransporte unidad : flota) {
                double llegada = libreDesde.get(unidad.getCodigo()) + evaluadorCosto.minutosDeViaje(unidad.getTipoUnidad(),
                        grafo.distanciaKm(almacenDe.get(unidad.getCodigo()).getUbicacion(), pedido.getUbicacion()));
                if (llegada < llegadaPrimera) {
                    llegadaPrimera = llegada;
                    primera = unidad;
                }
                if (evaluadorCosto.obtenerCapacidad(unidad.getTipoUnidad()) >= pedido.getCantidadProducto()
                        && llegada < llegadaCompleta) {
                    llegadaCompleta = llegada;
                    completa = unidad;
                }
            }
            UnidadTransporte elegida = completa != null && llegadaCompleta <= pedido.getMinutoLimiteEntrega()
                    ? completa : primera;
            if (elegida == null) {
                sinUnidad.add(pedido);
                continue;
            }
            int capacidad = evaluadorCosto.obtenerCapacidad(elegida.getTipoUnidad());
            if (pedido.getCantidadProducto() > capacidad) {
                Pedido[] porciones = partir(pedido, capacidad);
                pedido = porciones[0];
                cola.add(0, porciones[1]);
            }
            List<Pedido> viaje = new ArrayList<>(List.of(pedido));
            int espacio = capacidad - pedido.getCantidadProducto();
            for (int i = 0; i < cola.size() && espacio > 0; i++) {
                Pedido otro = cola.get(i);
                if (otro.getUbicacion().equals(pedido.getUbicacion()) && otro.getCantidadProducto() <= espacio) {
                    viaje.add(otro);
                    espacio -= otro.getCantidadProducto();
                    cola.remove(i--);
                }
            }
            Ruta ruta = constructorRutas.construir(elegida, almacenDe.get(elegida.getCodigo()), viaje,
                    libreDesde.get(elegida.getCodigo()), grafo, almacenes);
            nuevas.add(ruta);
            programadas++;
            entregas += viaje.size();
            libreDesde.put(elegida.getCodigo(), ruta.getMinutoFin());
            almacenDe.put(elegida.getCodigo(), ruta.getAlmacenDestino());
        }
        if (programadas > 0) {
            log.info("Operacion dia a dia: {} viaje(s) adicionales con {} entrega(s) que el algoritmo no asigno",
                    programadas, entregas);
        }
        return sinUnidad;
    }

    private static Almacen almacenEn(Nodo ubicacion, List<Almacen> almacenes, Almacen central, Grafo grafo) {
        if (ubicacion == null) {
            return central;
        }
        Almacen mejor = central;
        double menor = Double.MAX_VALUE;
        for (Almacen almacen : almacenes) {
            double distancia = grafo.distanciaKm(ubicacion, almacen.getUbicacion());
            if (distancia < menor) {
                menor = distancia;
                mejor = almacen;
            }
        }
        return mejor;
    }

    /** Ningun pedido pendiente puede perderse entre rutas canceladas y nuevas. */
    private void asegurarCobertura(int minuto) {
        Set<Pedido> cubiertos = Collections.newSetFromMap(new IdentityHashMap<>());
        rutas.forEach(ruta -> cubiertos.addAll(ruta.getPedidosAsignados()));
        cubiertos.addAll(sinAsignar);
        for (Map.Entry<Long, List<Pedido>> entrada : partesPorPedido.entrySet()) {
            Pedido original = registrados.get(entrada.getKey());
            if (original == null || original.getEstado() == EstadoPedido.ENTREGADO) {
                continue;
            }
            for (Pedido parte : entrada.getValue()) {
                if (!cubiertos.contains(parte)) {
                    log.warn("Pedido {} sin ruta tras replanificar en el minuto {}: vuelve a la cola", parte.getCodigo(), minuto);
                    sinAsignar.add(parte);
                }
            }
        }
    }

    /** Unidad en ruta que podria cambiar de destino. */
    private static final class EnTransito {
        private final Ruta ruta;
        private final int indiceNodo;
        private final Nodo nodo;
        private final int minuto;
        private final List<ParadaRuta> pendientes;
        private final int limiteMasCercano;
        private int cargaLibre;
        private double reloj;
        private Nodo ultimaPosicion;
        private final List<Pedido> prioritarios = new ArrayList<>();

        private EnTransito(Ruta ruta, int indiceNodo, List<ParadaRuta> pendientes) {
            this.ruta = ruta;
            this.indiceNodo = indiceNodo;
            this.nodo = ruta.getSecuenciaNodos().get(indiceNodo);
            this.minuto = ruta.getMinutosPorNodo().get(indiceNodo);
            this.pendientes = pendientes;
            this.limiteMasCercano = pendientes.stream()
                    .mapToInt(parada -> parada.getPedido().getMinutoLimiteEntrega()).min().orElse(Integer.MAX_VALUE);
            this.cargaLibre = pendientes.stream().mapToInt(parada -> parada.getPedido().getCantidadProducto()).sum();
            this.reloj = minuto;
            this.ultimaPosicion = nodo;
        }
    }

    /**
     * Desvio por prioridad: los pedidos priorizados (plazo menor a 36 h) que
     * una unidad en ruta puede atender a tiempo con la carga que lleva para
     * pedidos menos urgentes se le asignan, y la unidad cambia de destino. Si
     * una unidad libre en un almacen llegaria antes, el pedido queda para el
     * planificador. Devuelve los pedidos que aun deben planificarse.
     */
    private List<Pedido> desviarPorPrioridad(int minuto, List<Ruta> conservadas, List<Pedido> porPlanificar,
                                             List<UnidadTransporte> flota, Grafo grafo, List<Almacen> almacenes) {
        List<Pedido> prioritarios = porPlanificar.stream()
                .filter(pedido -> pedido.getPlazoHoras() < PLAZO_REGULAR_HORAS && pedido.getMinutoLimiteEntrega() > minuto)
                .sorted(Comparator.comparingInt(Pedido::getMinutoLimiteEntrega))
                .toList();
        if (prioritarios.isEmpty()) {
            return porPlanificar;
        }
        List<EnTransito> enTransito = new ArrayList<>();
        for (Ruta ruta : conservadas) {
            if (ruta.isInterrumpidaPorAveria() || ruta.getMinutoSalidaAlmacen() > minuto) {
                continue;
            }
            List<ParadaRuta> pendientes = ruta.getParadas().stream()
                    .filter(parada -> parada.getMinutoLlegada() > minuto)
                    .toList();
            if (pendientes.isEmpty()) {
                continue;
            }
            List<Integer> minutos = ruta.getMinutosPorNodo();
            for (int i = 0; i < minutos.size(); i++) {
                if (minutos.get(i) >= minuto) {
                    enTransito.add(new EnTransito(ruta, i, pendientes));
                    break;
                }
            }
        }
        if (enTransito.isEmpty()) {
            return porPlanificar;
        }

        List<UnidadTransporte> libres = new ArrayList<>(flota.stream()
                .filter(unidad -> unidad.estaOperativa(minuto) && unidad.getMinutoLibreDesde() <= minuto)
                .toList());
        List<Pedido> restantes = new ArrayList<>(porPlanificar);
        Deque<Pedido> cola = new ArrayDeque<>(prioritarios);
        while (!cola.isEmpty()) {
            Pedido pedido = cola.pollFirst();
            EnTransito elegida = null;
            double mejorLlegada = Double.MAX_VALUE;
            for (EnTransito candidata : enTransito) {
                if (candidata.cargaLibre <= 0
                        || pedido.getMinutoLimiteEntrega() + MARGEN_PRIORIDAD_MINUTOS >= candidata.limiteMasCercano) {
                    continue;
                }
                double llegada = candidata.reloj + evaluadorCosto.minutosDeViaje(
                        candidata.ruta.getUnidadTransporte().getTipoUnidad(),
                        grafo.distanciaKm(candidata.ultimaPosicion, pedido.getUbicacion()));
                if (llegada <= pedido.getMinutoLimiteEntrega() && llegada < mejorLlegada) {
                    mejorLlegada = llegada;
                    elegida = candidata;
                }
            }
            if (elegida == null) {
                continue;
            }
            UnidadTransporte libre = unidadLibreMasRapida(libres, pedido, minuto, grafo);
            if (libre != null && minuto + evaluadorCosto.minutosDeViaje(libre.getTipoUnidad(),
                    grafo.distanciaKm(libre.getUbicacion(), pedido.getUbicacion())) <= mejorLlegada) {
                libres.remove(libre);
                continue;
            }
            Pedido asignado = pedido;
            removerPorIdentidad(restantes, pedido);
            if (pedido.getCantidadProducto() > elegida.cargaLibre) {
                Pedido[] partes = partir(pedido, elegida.cargaLibre);
                asignado = partes[0];
                restantes.add(partes[1]);
                cola.addFirst(partes[1]);
            }
            elegida.prioritarios.add(asignado);
            elegida.cargaLibre -= asignado.getCantidadProducto();
            elegida.reloj = mejorLlegada + ConstantesPaqrap.MINUTOS_ENTREGA_DESTINATARIO;
            elegida.ultimaPosicion = asignado.getUbicacion();
        }

        for (EnTransito candidata : enTransito) {
            if (candidata.prioritarios.isEmpty()) {
                continue;
            }
            List<Pedido> secuencia = new ArrayList<>(candidata.prioritarios);
            List<String> retirados = new ArrayList<>();
            int espacio = candidata.cargaLibre;
            for (ParadaRuta parada : candidata.pendientes) {
                Pedido pedido = parada.getPedido();
                if (pedido.getCantidadProducto() <= espacio) {
                    secuencia.add(pedido);
                    espacio -= pedido.getCantidadProducto();
                } else {
                    restantes.add(pedido);
                    retirados.add(pedido.getCodigo());
                }
            }
            UnidadTransporte unidad = candidata.ruta.getUnidadTransporte();
            Almacen puntoDeDesvio = new Almacen("EN-RUTA-" + unidad.getCodigo(), TipoAlmacen.INTERMEDIO, candidata.nodo, 0);
            Ruta continuacion = constructorRutas.construir(unidad, puntoDeDesvio, secuencia, candidata.minuto, grafo, almacenes);
            candidata.ruta.desviar(candidata.indiceNodo, minuto, continuacion);
            List<String> nuevos = candidata.prioritarios.stream().map(Pedido::getCodigo).toList();
            cambios.addFirst(new OperacionResponse.CambioDestinoDto(unidad.getCodigo(), candidata.minuto,
                    candidata.nodo.getX(), candidata.nodo.getY(), nuevos, retirados));
            while (cambios.size() > MAXIMO_CAMBIOS_REPORTADOS) {
                cambios.removeLast();
            }
            log.info("Desvio por prioridad: {} cambia de destino en ({},{}) minuto {} para atender {}; deja {}",
                    unidad.getCodigo(), candidata.nodo.getX(), candidata.nodo.getY(), candidata.minuto, nuevos, retirados);
        }
        return restantes;
    }

    private UnidadTransporte unidadLibreMasRapida(List<UnidadTransporte> libres, Pedido pedido, int minuto, Grafo grafo) {
        UnidadTransporte mejor = null;
        double menor = Double.MAX_VALUE;
        for (UnidadTransporte unidad : libres) {
            if (evaluadorCosto.obtenerCapacidad(unidad.getTipoUnidad()) < pedido.getCantidadProducto()
                    || unidad.getUbicacion() == null) {
                continue;
            }
            double llegada = minuto + evaluadorCosto.minutosDeViaje(unidad.getTipoUnidad(),
                    grafo.distanciaKm(unidad.getUbicacion(), pedido.getUbicacion()));
            if (llegada < menor) {
                menor = llegada;
                mejor = unidad;
            }
        }
        return mejor;
    }

    /**
     * Parte un pedido en dos entregas: la primera con {@code cantidad} unidades.
     * Las porciones de una misma parte se numeran en orden (R-0001/2.1, .2,
     * .3...) aunque se vuelvan a dividir, para que el codigo no crezca.
     */
    private Pedido[] partir(Pedido pedido, int cantidad) {
        String codigo = pedido.getCodigo();
        int punto = codigo.indexOf('.');
        String raiz = punto < 0 ? codigo : codigo.substring(0, punto);
        int porciones = porcionesPorParte.getOrDefault(raiz, 0);
        porcionesPorParte.put(raiz, porciones + 2);
        Pedido primera = new Pedido(pedido.getClienteId(), pedido.getUbicacion(), cantidad,
                pedido.getPlazoHoras(), pedido.getMinutoSimulacion());
        primera.setCodigo(raiz + "." + (porciones + 1));
        Pedido segunda = new Pedido(pedido.getClienteId(), pedido.getUbicacion(),
                pedido.getCantidadProducto() - cantidad, pedido.getPlazoHoras(), pedido.getMinutoSimulacion());
        segunda.setCodigo(raiz + "." + (porciones + 2));
        Long id = pedidoDeParte.remove(pedido);
        if (id != null) {
            pedidoDeParte.put(primera, id);
            pedidoDeParte.put(segunda, id);
            List<Pedido> partes = partesPorPedido.get(id);
            if (partes != null) {
                for (int i = 0; i < partes.size(); i++) {
                    if (partes.get(i) == pedido) {
                        partes.set(i, primera);
                        partes.add(i + 1, segunda);
                        break;
                    }
                }
            }
        }
        return new Pedido[]{primera, segunda};
    }

    private static void removerPorIdentidad(List<Pedido> lista, Pedido pedido) {
        for (int i = 0; i < lista.size(); i++) {
            if (lista.get(i) == pedido) {
                lista.remove(i);
                return;
            }
        }
    }

    /**
     * Flota en un minuto: mantenimiento del dia, y cada unidad en el almacen
     * donde termina su ultima ruta y ocupada hasta que llega a el.
     */
    private List<UnidadTransporte> flotaEn(int minuto, List<Ruta> rutasVigentes, Almacen central) {
        List<UnidadTransporte> flota = cargadorEscenario.construirFlota(null, null, null, central.getUbicacion());
        cargadorEscenario.aplicarMantenimiento(flota, mantenimientos, mesBase.getMonthValue(),
                minuto / ConstantesPaqrap.MINUTOS_POR_DIA + 1, minuto);
        Map<String, Ruta> ultimaPorUnidad = new HashMap<>();
        for (Ruta ruta : rutasVigentes) {
            ultimaPorUnidad.merge(ruta.getUnidadTransporte().getCodigo(), ruta,
                    (actual, otra) -> otra.getMinutoFin() > actual.getMinutoFin() ? otra : actual);
        }
        for (UnidadTransporte unidad : flota) {
            Ruta ultima = ultimaPorUnidad.get(unidad.getCodigo());
            if (ultima == null) {
                continue;
            }
            unidad.setUbicacion(ultima.getAlmacenDestino().getUbicacion());
            if (ultima.getMinutoFin() > minuto) {
                unidad.ocuparHasta(ultima.getMinutoFin());
            }
        }
        return flota;
    }

    private static Almacen almacenCentral(List<Almacen> almacenes) {
        return almacenes.stream().filter(Almacen::esCentral).findFirst().orElse(almacenes.get(0));
    }

    // ============================================================ ENTREGAS E HISTORIAL

    /** Marca en la base de datos los pedidos cuyas partes ya llegaron todas a destino. */
    private boolean marcarEntregados(int minuto) {
        Map<Pedido, Integer> llegadas = new IdentityHashMap<>();
        for (Ruta ruta : rutas) {
            for (ParadaRuta parada : ruta.getParadas()) {
                llegadas.put(parada.getPedido(), parada.getMinutoLlegada());
            }
        }
        List<Pedido> entregados = new ArrayList<>();
        for (Map.Entry<Long, Pedido> entrada : registrados.entrySet()) {
            Pedido pedido = entrada.getValue();
            if (pedido.getEstado() == EstadoPedido.ENTREGADO) {
                continue;
            }
            List<Pedido> partes = partesPorPedido.getOrDefault(entrada.getKey(), List.of());
            boolean todas = !partes.isEmpty() && partes.stream()
                    .allMatch(parte -> llegadas.containsKey(parte) && llegadas.get(parte) <= minuto);
            if (todas) {
                pedido.setEstado(EstadoPedido.ENTREGADO);
                entregados.add(pedido);
            }
        }
        if (!entregados.isEmpty()) {
            try {
                pedidoRepository.saveAll(entregados);
            } catch (RuntimeException e) {
                log.warn("No se pudo marcar como entregados {} pedido(s): {}", entregados.size(), e.getMessage());
            }
        }
        return !entregados.isEmpty();
    }

    /**
     * Olvida las rutas terminadas hace mas de un dia y los pedidos ya
     * entregados de entonces. Una ruta se conserva mientras su pedido tenga
     * partes por entregar: es la constancia de que esa parte ya llego.
     */
    private void depurarHistorial(int minuto) {
        int limite = minuto - MINUTOS_HISTORIAL;
        marcarEntregados(minuto);
        rutas.removeIf(ruta -> ruta.getMinutoFin() < limite
                && ruta.getPedidosAsignados().stream().allMatch(this::pedidoEntregado));
        List<Long> antiguos = registrados.entrySet().stream()
                .filter(entrada -> entrada.getValue().getEstado() == EstadoPedido.ENTREGADO
                        && entrada.getValue().getMinutoSimulacion() < limite - MINUTOS_HISTORIAL)
                .map(Map.Entry::getKey)
                .toList();
        for (Long id : antiguos) {
            registrados.remove(id);
            registradoPor.remove(id);
            List<Pedido> partes = partesPorPedido.remove(id);
            if (partes != null) {
                partes.forEach(pedidoDeParte::remove);
            }
        }
    }

    private boolean pedidoEntregado(Pedido parte) {
        Long id = pedidoDeParte.get(parte);
        Pedido original = id == null ? null : registrados.get(id);
        return original == null || original.getEstado() == EstadoPedido.ENTREGADO;
    }

    // ============================================================ ARCHIVOS DEL MES

    private void refrescarArchivosDelMes() {
        CatalogoDatos.ConjuntoDatos conjunto = catalogoDatos.conjuntoDelMes(mesBase.getYear(), mesBase.getMonthValue());
        archivoBloqueos = conjunto.archivoBloqueos();
        archivoMantenimiento = conjunto.archivoMantenimiento();
        try {
            bloqueosDelMes = archivoBloqueos == null
                    ? List.of()
                    : lectorBloqueos.leer(localizador.localizar(archivoBloqueos)).bloqueos();
        } catch (RuntimeException e) {
            log.warn("No se pudieron leer los bloqueos de {}: {}", archivoBloqueos, e.getMessage());
            bloqueosDelMes = List.of();
        }
        try {
            mantenimientos = archivoMantenimiento == null
                    ? List.of()
                    : lectorMantenimiento.leer(localizador.localizar(archivoMantenimiento)).mantenimientos();
        } catch (RuntimeException e) {
            log.warn("No se pudo leer el mantenimiento de {}: {}", archivoMantenimiento, e.getMessage());
            mantenimientos = List.of();
        }
        firmaBloqueos = firmaArchivoBloqueos();
    }

    private String firmaArchivoBloqueos() {
        String nombre = String.format("bloqueo.%02d%02d.txt", mesBase.getYear() % 100, mesBase.getMonthValue());
        return localizador.listarArchivos().stream()
                .filter(archivo -> archivo.nombre().equals(nombre))
                .findFirst()
                .map(archivo -> nombre + ":" + archivo.tamanoBytes() + ":" + archivo.modificado() + ":" + archivo.subido())
                .orElse("");
    }

    private List<Bloqueo> bloqueosVigentes(int minuto) {
        int horizonte = minuto + HORIZONTE_BLOQUEOS_MINUTOS;
        return bloqueosDelMes.stream()
                .filter(bloqueo -> bloqueo.getInicioMinuto() < horizonte && bloqueo.getFinMinuto() > minuto)
                .toList();
    }

    // ============================================================ TIEMPO

    private void fijarMesBase(LocalDateTime instante) {
        mesBase = YearMonth.from(instante);
        inicioMesBase = mesBase.atDay(1).atStartOfDay();
    }

    private int minutoDe(LocalDateTime instante) {
        LocalDateTime base = inicioMesBase;
        if (base == null) {
            base = YearMonth.from(instante).atDay(1).atStartOfDay();
        }
        return (int) Duration.between(base, instante).toMinutes();
    }

    private LocalDateTime ahora() {
        return LocalDateTime.now(reloj);
    }

    /** Reloj que arranca en un instante y avanza {@code factor} veces mas rapido que el real. */
    static final class RelojAcelerado extends Clock {
        private final long inicioMs;
        private final long inicioRealMs;
        private final double factor;
        private final ZoneId zona;

        RelojAcelerado(Instant inicio, double factor, ZoneId zona) {
            this(inicio.toEpochMilli(), System.currentTimeMillis(), factor, zona);
        }

        private RelojAcelerado(long inicioMs, long inicioRealMs, double factor, ZoneId zona) {
            this.inicioMs = inicioMs;
            this.inicioRealMs = inicioRealMs;
            this.factor = factor;
            this.zona = zona;
        }

        @Override
        public ZoneId getZone() {
            return zona;
        }

        @Override
        public Clock withZone(ZoneId otraZona) {
            return new RelojAcelerado(inicioMs, inicioRealMs, factor, otraZona);
        }

        @Override
        public long millis() {
            return inicioMs + Math.round((System.currentTimeMillis() - inicioRealMs) * factor);
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis());
        }
    }

    /** Solo para pruebas: fija el reloj de la operacion. */
    void usarReloj(Clock nuevoReloj) {
        this.reloj = nuevoReloj.withZone(ZONA_OPERACION);
    }

    private int minutoActual() {
        return minutoDe(ahora());
    }

    // ============================================================ INSTANTANEA

    private void publicar() {
        version++;
        int minuto = minutoActual();
        try {
            instantanea = construirRespuesta(minuto);
        } catch (RuntimeException e) {
            log.error("No se pudo publicar el estado de la operacion dia a dia", e);
            if (instantanea == null) {
                throw e;
            }
        }
    }

    private OperacionResponse construirRespuesta(int minuto) {
        List<Almacen> almacenes = cargadorEscenario.construirAlmacenes();
        Almacen central = almacenCentral(almacenes);
        List<UnidadTransporte> flota = flotaEn(minuto, rutas, central);
        int dia = minuto / ConstantesPaqrap.MINUTOS_POR_DIA + 1;
        List<String> enMantenimiento = flota.stream()
                .filter(unidad -> !unidad.estaOperativa(minuto)
                        && unidad.getEstado() == EstadoUnidad.EN_MANTENIMIENTO)
                .map(UnidadTransporte::getCodigo)
                .toList();
        List<Bloqueo> vigentes = bloqueosVigentes(minuto);
        List<Ruta> ordenadas = rutas.stream().sorted(Comparator.comparingInt(Ruta::getMinutoSalidaAlmacen)).toList();

        int minutoInicio = Math.min(minutoInicioOperacion, ordenadas.stream()
                .mapToInt(Ruta::getMinutoSalidaAlmacen).min().orElse(minutoInicioOperacion));
        minutoInicio = Math.max(0, Math.min(minutoInicio, minuto));
        int minutoFin = Math.max(minuto + ConstantesPaqrap.MINUTOS_DURACION_TURNO,
                ordenadas.stream().mapToInt(Ruta::getMinutoFin).max().orElse(0));
        int partesActivas = sinAsignar.size() + ordenadas.stream().mapToInt(ruta -> ruta.getParadas().size()).sum();

        ExperimentacionResponse.EscenarioDto escenario = new ExperimentacionResponse.EscenarioDto(
                "Registro en línea",
                archivoBloqueos,
                archivoMantenimiento,
                mesBase.getYear(),
                mesBase.getMonthValue(),
                dia,
                minutoInicio,
                minutoFin,
                partesActivas,
                registrados.size(),
                vigentes.size(),
                bloqueosDelMes.size(),
                generadorAleatorio.getSemillaPorDefecto(),
                List.of(),
                almacenes.stream().map(mapeador::aAlmacenDto).toList(),
                vigentes.stream().map(mapeador::aBloqueoDto).toList(),
                flota.stream().map(mapeador::aUnidadDto).toList(),
                enMantenimiento,
                false,
                null,
                null,
                null,
                enMantenimiento.stream()
                        .map(codigo -> new ExperimentacionResponse.MantenimientoDto(codigo, dia,
                                (dia - 1) * ConstantesPaqrap.MINUTOS_POR_DIA, dia * ConstantesPaqrap.MINUTOS_POR_DIA))
                        .toList());

        double distancia = ordenadas.stream().mapToDouble(Ruta::getDistanciaKm).sum();
        double costo = ordenadas.stream().mapToDouble(evaluadorCosto::calcularCostoOperativo).sum();
        int vencidos = (int) sinAsignar.stream().filter(pedido -> pedido.getMinutoLimiteEntrega() <= minuto).count();
        ExperimentacionResponse.MetricasDto metricas = new ExperimentacionResponse.MetricasDto(
                partesActivas,
                ordenadas.stream().mapToInt(ruta -> ruta.getParadas().size()).sum(),
                sinAsignar.size(),
                ordenadas.stream().mapToLong(Ruta::contarParadasFueraDePlazo).sum(),
                (int) ordenadas.stream().map(ruta -> ruta.getUnidadTransporte().getCodigo()).distinct().count(),
                (int) flota.stream().filter(unidad -> unidad.estaOperativa(minuto)).count(),
                distancia,
                costo,
                0.0,
                1.0 / (1.0 + costo),
                computoMsAcumulado,
                vencidos,
                sinAsignar.size() - vencidos);
        ExperimentacionResponse.EjecucionDto ejecucion = new ExperimentacionResponse.EjecucionDto(
                nombreAlgoritmo,
                metricas,
                ordenadas.stream().map(mapeador::aRutaDto).toList(),
                sinAsignar.stream().map(pedido -> mapeador.aPedidoPendienteDto(pedido, Integer.MAX_VALUE)).toList(),
                List.of());

        Map<Pedido, Ruta> rutaDeParte = new IdentityHashMap<>();
        Map<Pedido, ParadaRuta> paradaDeParte = new IdentityHashMap<>();
        for (Ruta ruta : ordenadas) {
            for (ParadaRuta parada : ruta.getParadas()) {
                rutaDeParte.put(parada.getPedido(), ruta);
                paradaDeParte.put(parada.getPedido(), parada);
            }
        }
        List<OperacionResponse.PedidoOperacionDto> pedidosDto = new ArrayList<>();
        List<Map.Entry<Long, Pedido>> entradas = new ArrayList<>(registrados.entrySet());
        Collections.reverse(entradas);
        for (Map.Entry<Long, Pedido> entrada : entradas) {
            List<Pedido> partes = partesPorPedido.getOrDefault(entrada.getKey(), List.of());
            pedidosDto.add(aPedidoOperacionDto(entrada.getValue(), partes, rutaDeParte, paradaDeParte,
                    minuto, registradoPor.get(entrada.getKey())));
        }

        long inicioMesEpochMs = inicioMesBase.atZone(ZONA_OPERACION).toInstant().toEpochMilli();
        return new OperacionResponse(
                version,
                reloj.millis(),
                inicioMesEpochMs,
                algoritmo,
                replanificando,
                minutoUltimaReplanificacion,
                new ExperimentacionResponse(escenario, List.of(ejecucion)),
                List.copyOf(cambios),
                pedidosDto,
                aceleracion);
    }

    private OperacionResponse.PedidoOperacionDto aPedidoOperacionDto(Pedido pedido, List<Pedido> partes,
                                                                    Map<Pedido, Ruta> rutaDeParte,
                                                                    Map<Pedido, ParadaRuta> paradaDeParte,
                                                                    int minuto, String usuario) {
        boolean entregadoEnBase = pedido.getEstado() == EstadoPedido.ENTREGADO;
        int entregadas = 0;
        int enRuta = 0;
        int programadas = 0;
        boolean atrasado = false;
        Integer ultimaLlegada = null;
        boolean todasConUnidad = !partes.isEmpty();
        Set<String> unidades = new LinkedHashSet<>();
        for (Pedido parte : partes) {
            ParadaRuta parada = paradaDeParte.get(parte);
            Ruta ruta = rutaDeParte.get(parte);
            if (parada == null || ruta == null) {
                todasConUnidad = false;
                if (minuto > parte.getMinutoLimiteEntrega()) {
                    atrasado = true;
                }
                continue;
            }
            unidades.add(ruta.getUnidadTransporte().getCodigo());
            ultimaLlegada = ultimaLlegada == null ? parada.getMinutoLlegada() : Math.max(ultimaLlegada, parada.getMinutoLlegada());
            if (!parada.cumplePlazo()) {
                atrasado = true;
            }
            if (parada.getMinutoLlegada() <= minuto) {
                entregadas++;
            } else if (ruta.getMinutoSalidaAlmacen() <= minuto) {
                enRuta++;
            } else {
                programadas++;
            }
        }
        String estado;
        if (entregadoEnBase || (!partes.isEmpty() && entregadas == partes.size())) {
            estado = "ENTREGADO";
            entregadas = partes.size();
        } else if (entregadas > 0 || enRuta > 0) {
            estado = "EN_RUTA";
        } else if (todasConUnidad && programadas > 0) {
            estado = "PROGRAMADO";
        } else {
            estado = "PENDIENTE";
        }
        long registradoEpochMs = pedido.getRegistradoEn() != null
                ? pedido.getRegistradoEn().atZone(ZONA_OPERACION).toInstant().toEpochMilli()
                : reloj.millis();
        return new OperacionResponse.PedidoOperacionDto(
                pedido.getId() != null ? pedido.getId() : 0,
                pedido.getCodigo(),
                pedido.getClienteId(),
                pedido.getUbicacion().getX(),
                pedido.getUbicacion().getY(),
                pedido.getCantidadProducto(),
                pedido.getPlazoHoras(),
                registradoEpochMs,
                pedido.getMinutoSimulacion(),
                pedido.getMinutoLimiteEntrega(),
                partes.isEmpty() ? "PENDIENTE" : estado,
                todasConUnidad ? ultimaLlegada : null,
                atrasado,
                Math.max(1, partes.size()),
                entregadas,
                List.copyOf(unidades),
                usuario);
    }
}
