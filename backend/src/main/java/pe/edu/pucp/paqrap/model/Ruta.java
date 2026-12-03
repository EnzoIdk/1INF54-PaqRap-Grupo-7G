package pe.edu.pucp.paqrap.model;

import pe.edu.pucp.paqrap.enums.TipoAveria;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Secuencia ordenada de paradas que una unidad de transporte atiende en un
 * turno, partiendo del almacen donde se abastecio.
 *
 * <p>Distingue dos niveles de detalle: las {@link ParadaRuta}, que son los
 * destinos de los pedidos asignados, y la {@code secuenciaNodos}, que es la
 * polilinea nodo a nodo sobre la reticula que el visualizador recorre para
 * animar el desplazamiento de la unidad.</p>
 */
public class Ruta {

    private final UnidadTransporte unidadTransporte;
    private final Almacen almacenOrigen;
    private Almacen almacenDestino;
    private final int minutoSalidaAlmacen;
    private int minutoInicioRetorno;
    private int minutoLlegadaAlmacen;
    private final List<ParadaRuta> paradas = new ArrayList<>();
    private final List<Nodo> secuenciaNodos = new ArrayList<>();
    private final List<Integer> minutosPorNodo = new ArrayList<>();
    private double distanciaKm;
    private Integer minutoInicioAlimentacion;
    private Integer minutoFinAlimentacion;
    private boolean alimentacionDentroDeVentana;
    /** Ruta interrumpida por una averia de su unidad (la unidad queda detenida donde fallo). */
    private TipoAveria averia;
    private int minutoAveria;
    private int minutoDisponibleTrasAveria;
    private Almacen almacenTraslado;
    private Integer minutoTraslado;
    /** Ruta creada al replanificar los pedidos de una unidad averiada. */
    private boolean rescate;
    /** Minuto en que la unidad cambio de destino por un pedido mas prioritario (operacion dia a dia). */
    private Integer minutoDesvio;

    public Ruta(UnidadTransporte unidadTransporte, Almacen almacenOrigen, int minutoSalidaAlmacen) {
        this.unidadTransporte = unidadTransporte;
        this.almacenOrigen = almacenOrigen;
        this.almacenDestino = almacenOrigen;
        this.minutoSalidaAlmacen = minutoSalidaAlmacen;
        this.minutoInicioRetorno = minutoSalidaAlmacen;
        this.minutoLlegadaAlmacen = minutoSalidaAlmacen;
    }

    public void agregarParada(ParadaRuta parada) {
        paradas.add(parada);
        distanciaKm += parada.getDistanciaKmDesdeAnterior();
        this.minutoInicioRetorno = parada.getMinutoSalida();
    }

    public void definirRetorno(Almacen almacenDestino, double distanciaRetornoKm, int minutoInicioRetorno, int minutoLlegadaAlmacen) {
        this.almacenDestino = almacenDestino;
        this.distanciaKm += distanciaRetornoKm;
        this.minutoInicioRetorno = minutoInicioRetorno;
        this.minutoLlegadaAlmacen = minutoLlegadaAlmacen;
    }

    /**
     * Fija el recorrido de la unidad: la polilinea nodo a nodo y el minuto de
     * simulacion en que la unidad pasa por cada uno de esos nodos. Ambas
     * listas tienen el mismo tamano, de modo que el visualizador puede
     * interpolar la posicion de la unidad en cualquier instante.
     */
    public void definirRecorrido(List<Nodo> nodos, List<Integer> minutos) {
        if (nodos.size() != minutos.size()) {
            throw new IllegalArgumentException(
                    "El recorrido necesita un minuto por nodo: " + nodos.size() + " nodos y " + minutos.size() + " minutos");
        }
        secuenciaNodos.clear();
        secuenciaNodos.addAll(nodos);
        minutosPorNodo.clear();
        minutosPorNodo.addAll(minutos);
    }

    public UnidadTransporte getUnidadTransporte() {
        return unidadTransporte;
    }

    public Almacen getAlmacenOrigen() {
        return almacenOrigen;
    }

    public Almacen getAlmacenDestino() {
        return almacenDestino != null ? almacenDestino : almacenOrigen;
    }

    public int getMinutoInicioRetorno() {
        return minutoInicioRetorno;
    }

    public int getMinutoLlegadaAlmacen() {
        return minutoLlegadaAlmacen;
    }

    public List<ParadaRuta> getParadas() {
        return Collections.unmodifiableList(paradas);
    }

    public List<Nodo> getSecuenciaNodos() {
        return Collections.unmodifiableList(secuenciaNodos);
    }

    /** Minuto de simulacion en que la unidad alcanza cada nodo del recorrido. */
    public List<Integer> getMinutosPorNodo() {
        return Collections.unmodifiableList(minutosPorNodo);
    }

    public List<Pedido> getPedidosAsignados() {
        return paradas.stream().map(ParadaRuta::getPedido).toList();
    }

    public double getDistanciaKm() {
        return distanciaKm;
    }

    /** Paquetes del producto P que la unidad lleva a bordo al salir del almacen. */
    public int getCargaTotal() {
        return paradas.stream().mapToInt(parada -> parada.getPedido().getCantidadProducto()).sum();
    }

    public boolean estaVacia() {
        return paradas.isEmpty();
    }

    /** Minuto de simulacion en que la unidad sale del almacen de origen. */
    public int getMinutoSalidaAlmacen() {
        return minutoSalidaAlmacen;
    }

    /** Minuto de simulacion en que la unidad termina su recorrido al retornar al almacen. */
    public int getMinutoFin() {
        if (averia != null) {
            // Interrumpida: termina donde y cuando fallo la unidad, aunque no alcanzara a entregar nada.
            return minutoLlegadaAlmacen;
        }
        if (paradas.isEmpty()) {
            return minutoSalidaAlmacen;
        }
        return minutoLlegadaAlmacen > 0 ? minutoLlegadaAlmacen : paradas.get(paradas.size() - 1).getMinutoSalida();
    }

    /** Hora de alimentacion del conductor (RF-26, RF-27); la decide {@code ProgramadorAlimentacion}. */
    public void programarAlimentacion(int minutoInicio, int minutoFin, boolean dentroDeVentana) {
        this.minutoInicioAlimentacion = minutoInicio;
        this.minutoFinAlimentacion = minutoFin;
        this.alimentacionDentroDeVentana = dentroDeVentana;
    }

    public Integer getMinutoInicioAlimentacion() {
        return minutoInicioAlimentacion;
    }

    public Integer getMinutoFinAlimentacion() {
        return minutoFinAlimentacion;
    }

    public boolean isAlimentacionDentroDeVentana() {
        return alimentacionDentroDeVentana;
    }

    public long contarParadasFueraDePlazo() {
        return paradas.stream().filter(parada -> !parada.cumplePlazo()).count();
    }

    // ============================================================ AVERIAS

    /**
     * Interrumpe la ruta en el minuto de una averia: conserva el recorrido y
     * las entregas hechas hasta ese minuto, deja a la unidad detenida en el
     * nodo donde fallo y devuelve los pedidos que quedaron sin entregar para
     * que se replanifiquen.
     *
     * @param almacenTraslado almacen al que pasan la unidad y su carga (central en T2/T3), o nulo
     * @param minutoTraslado minuto en que ocurre ese traslado, o nulo
     */
    public List<Pedido> interrumpirPorAveria(TipoAveria tipo, int minuto, int minutoDisponible,
                                             Almacen almacenTraslado, Integer minutoTraslado) {
        List<Pedido> pendientes = new ArrayList<>();
        Iterator<ParadaRuta> iterador = paradas.iterator();
        while (iterador.hasNext()) {
            ParadaRuta parada = iterador.next();
            if (parada.getMinutoLlegada() > minuto) {
                pendientes.add(parada.getPedido());
                iterador.remove();
            }
        }

        // Recorrido hasta el ultimo nodo alcanzado: la unidad queda ahi.
        List<Nodo> nodos = new ArrayList<>();
        List<Integer> minutos = new ArrayList<>();
        for (int i = 0; i < secuenciaNodos.size() && minutosPorNodo.get(i) <= minuto; i++) {
            nodos.add(secuenciaNodos.get(i));
            minutos.add(minutosPorNodo.get(i));
        }
        if (nodos.isEmpty() && !secuenciaNodos.isEmpty()) {
            nodos.add(secuenciaNodos.get(0));
            minutos.add(minutoSalidaAlmacen);
        }
        if (!nodos.isEmpty()) {
            nodos.add(nodos.get(nodos.size() - 1));
            minutos.add(Math.max(minuto, minutos.get(minutos.size() - 1)));
        }
        double recorridoKm = 0;
        for (int i = 1; i < nodos.size(); i++) {
            recorridoKm += Math.abs(nodos.get(i).getX() - nodos.get(i - 1).getX())
                    + Math.abs(nodos.get(i).getY() - nodos.get(i - 1).getY());
        }
        definirRecorrido(nodos, minutos);
        this.distanciaKm = recorridoKm;
        this.minutoInicioRetorno = minuto;
        this.minutoLlegadaAlmacen = minuto;
        this.almacenDestino = almacenTraslado != null ? almacenTraslado : almacenDestino;
        if (minutoInicioAlimentacion != null && minutoInicioAlimentacion >= minuto) {
            minutoInicioAlimentacion = null;
            minutoFinAlimentacion = null;
            alimentacionDentroDeVentana = false;
        }
        this.averia = tipo;
        this.minutoAveria = minuto;
        this.minutoDisponibleTrasAveria = minutoDisponible;
        this.almacenTraslado = almacenTraslado;
        this.minutoTraslado = minutoTraslado;
        return pendientes;
    }

    /** Nodo donde la unidad quedo detenida por la averia (o donde termina la ruta). */
    public Nodo getNodoFinal() {
        return secuenciaNodos.isEmpty() ? almacenOrigen.getUbicacion() : secuenciaNodos.get(secuenciaNodos.size() - 1);
    }

    public boolean isInterrumpidaPorAveria() {
        return averia != null;
    }

    public TipoAveria getAveria() {
        return averia;
    }

    public int getMinutoAveria() {
        return minutoAveria;
    }

    public int getMinutoDisponibleTrasAveria() {
        return minutoDisponibleTrasAveria;
    }

    public Almacen getAlmacenTraslado() {
        return almacenTraslado;
    }

    public Integer getMinutoTraslado() {
        return minutoTraslado;
    }

    public boolean isRescate() {
        return rescate;
    }

    /** Marca la ruta y todas sus paradas como replanificadas por una averia. */
    public void marcarRescate() {
        this.rescate = true;
        paradas.forEach(ParadaRuta::marcarReasignada);
    }

    // ============================================================ DESVIO POR PRIORIDAD

    /**
     * Cambia el destino de una ruta en curso (operacion dia a dia): conserva
     * el recorrido hasta el nodo {@code indiceNodo} y las entregas que la
     * unidad ya alcanzo en el minuto {@code minutoReplanificacion}; desde ese
     * nodo sigue la {@code continuacion}, construida desde el mismo nodo y
     * minuto con la carga que la unidad lleva a bordo.
     */
    public void desviar(int indiceNodo, int minutoReplanificacion, Ruta continuacion) {
        paradas.removeIf(parada -> parada.getMinutoLlegada() > minutoReplanificacion);
        paradas.addAll(continuacion.getParadas());

        List<Nodo> nodos = new ArrayList<>(secuenciaNodos.subList(0, indiceNodo + 1));
        List<Integer> minutos = new ArrayList<>(minutosPorNodo.subList(0, indiceNodo + 1));
        double recorridoKm = 0;
        for (int i = 1; i < nodos.size(); i++) {
            recorridoKm += Math.abs(nodos.get(i).getX() - nodos.get(i - 1).getX())
                    + Math.abs(nodos.get(i).getY() - nodos.get(i - 1).getY());
        }
        List<Nodo> nuevos = continuacion.getSecuenciaNodos();
        List<Integer> minutosNuevos = continuacion.getMinutosPorNodo();
        for (int i = 1; i < nuevos.size(); i++) {
            nodos.add(nuevos.get(i));
            minutos.add(minutosNuevos.get(i));
        }
        int minutoCorte = minutosPorNodo.get(indiceNodo);
        definirRecorrido(nodos, minutos);

        this.distanciaKm = recorridoKm + continuacion.getDistanciaKm();
        this.almacenDestino = continuacion.getAlmacenDestino();
        this.minutoInicioRetorno = continuacion.getMinutoInicioRetorno();
        this.minutoLlegadaAlmacen = continuacion.getMinutoLlegadaAlmacen();
        if (continuacion.getMinutoInicioAlimentacion() != null) {
            programarAlimentacion(continuacion.getMinutoInicioAlimentacion(),
                    continuacion.getMinutoFinAlimentacion(), continuacion.isAlimentacionDentroDeVentana());
        } else if (minutoInicioAlimentacion != null && minutoInicioAlimentacion >= minutoCorte) {
            minutoInicioAlimentacion = null;
            minutoFinAlimentacion = null;
            alimentacionDentroDeVentana = false;
        }
        this.minutoDesvio = minutoCorte;
    }

    public boolean isDesviada() {
        return minutoDesvio != null;
    }

    public Integer getMinutoDesvio() {
        return minutoDesvio;
    }
}
