package pe.edu.pucp.paqrap.dto;

import java.util.List;

/**
 * Estado de la operacion dia a dia, compartido por todos los usuarios: el
 * plan vigente (con el mismo formato que la experimentacion, para que el
 * mapa lo dibuje igual), los pedidos registrados y los cambios de destino.
 *
 * @param version crece con cada cambio; el visualizador solo descarga el estado si cambio
 * @param ahoraEpochMs hora del servidor al responder, para sincronizar el reloj del visualizador
 * @param inicioMesEpochMs instante que corresponde al minuto 0 de la operacion (inicio del mes, hora de Lima)
 * @param algoritmo algoritmo con el que se replanifica (IACO o AGAESTW)
 * @param replanificando hay una replanificacion en curso
 * @param minutoUltimaReplanificacion minuto en que se replanifico por ultima vez, o -1
 * @param corrida plan vigente (escenario y una ejecucion)
 * @param cambiosDestino unidades que cambiaron de destino por un pedido mas prioritario
 * @param pedidos pedidos registrados en linea y su estado
 * @param aceleracion veces que el reloj de la operacion corre mas rapido que el real: 1 en la
 *                    operacion normal; mayor solo durante una demostracion grabada
 */
public record OperacionResponse(
        long version,
        long ahoraEpochMs,
        long inicioMesEpochMs,
        String algoritmo,
        boolean replanificando,
        int minutoUltimaReplanificacion,
        ExperimentacionResponse corrida,
        List<CambioDestinoDto> cambiosDestino,
        List<PedidoOperacionDto> pedidos,
        double aceleracion) {

    /** Copia con la hora del servidor (y su aceleracion) al momento de responder. */
    public OperacionResponse conHora(long ahora, double aceleracionVigente) {
        return new OperacionResponse(version, ahora, inicioMesEpochMs, algoritmo, replanificando,
                minutoUltimaReplanificacion, corrida, cambiosDestino, pedidos, aceleracionVigente);
    }

    /** Solo los pedidos, para la pantalla de registro. */
    public OperacionResponse soloPedidos() {
        return new OperacionResponse(version, ahoraEpochMs, inicioMesEpochMs, algoritmo, replanificando,
                minutoUltimaReplanificacion, null, cambiosDestino, pedidos, aceleracion);
    }

    /**
     * Una unidad en ruta que cambio de destino para atender pedidos mas
     * prioritarios con la carga que llevaba a bordo.
     *
     * @param pedidosNuevos pedidos prioritarios que pasa a atender
     * @param pedidosRetirados pedidos menos urgentes que deja para otra unidad
     */
    public record CambioDestinoDto(
            String codigoUnidad,
            int minuto,
            int posX,
            int posY,
            List<String> pedidosNuevos,
            List<String> pedidosRetirados) {
    }

    /**
     * Un pedido registrado en linea. Si supera la capacidad de la unidad mas
     * grande se entrega en partes; el estado resume el de todas ellas.
     *
     * @param estado PENDIENTE (sin unidad), PROGRAMADO, EN_RUTA o ENTREGADO
     * @param minutoEntregaEstimada llegada de la ultima parte, si ya tiene unidad
     * @param atrasado la entrega (estimada o real) supera el plazo, o vencio sin unidad
     */
    public record PedidoOperacionDto(
            long id,
            String codigo,
            String clienteId,
            int posX,
            int posY,
            int cantidadProducto,
            int plazoHoras,
            long registradoEpochMs,
            int minutoRegistro,
            int minutoLimite,
            String estado,
            Integer minutoEntregaEstimada,
            boolean atrasado,
            int partes,
            int partesEntregadas,
            List<String> unidades,
            String registradoPor) {
    }

    /** Resultado de registrar varios pedidos de un archivo. */
    public record ResultadoCargaPedidos(
            int lineasLeidas,
            int pedidosRegistrados,
            List<String> codigos,
            List<String> rechazos) {
    }
}
