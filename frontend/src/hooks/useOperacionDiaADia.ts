import { useEffect, useRef } from "react";
import { useSimulacionStore } from "../store/simulacionStore";
import { operacionService } from "../services/operacionService";
import { minutoOperacionActual } from "../utils/tiempoReal";

/** Cada cuánto se pregunta al servidor si la operación cambió (pedidos nuevos, replanificación). */
const SEGUNDOS_ENTRE_CONSULTAS = 3;

/**
 * Mantiene viva la operación día a día (RF-44) mientras el usuario navega
 * por cualquier pantalla: el reloj sigue la hora del servidor segundo a
 * segundo y el plan se actualiza en cuanto el servidor replanifica (porque
 * otro empleado registró un pedido, volvió una unidad o cambió un bloqueo).
 * La consulta lleva la versión conocida: si nada cambió, el servidor
 * responde sin cuerpo y no se descarga el plan.
 */
export function useOperacionDiaADia(): void {
  const tiempoReal = useSimulacionStore((estado) => estado.tiempoReal);
  const sincronizarTiempoReal = useSimulacionStore((estado) => estado.sincronizarTiempoReal);
  const consultandoRef = useRef(false);

  useEffect(() => {
    if (!tiempoReal) {
      return;
    }
    sincronizarTiempoReal(minutoOperacionActual());
    const reloj = window.setInterval(() => sincronizarTiempoReal(minutoOperacionActual()), 1000);
    return () => window.clearInterval(reloj);
  }, [tiempoReal, sincronizarTiempoReal]);

  useEffect(() => {
    if (!tiempoReal) {
      return;
    }
    const consultar = async () => {
      const estado = useSimulacionStore.getState();
      if (!estado.tiempoReal || estado.cargando || consultandoRef.current) {
        return;
      }
      consultandoRef.current = true;
      try {
        const respuesta = await operacionService.estado(estado.versionOperacion);
        const vigente = useSimulacionStore.getState();
        if (respuesta && respuesta.corrida && vigente.tiempoReal && !vigente.cargando) {
          vigente.registrarOperacion(respuesta, minutoOperacionActual());
        }
      } catch {
        // Un corte momentáneo de red no detiene la operación: se reintenta en la siguiente consulta.
      } finally {
        consultandoRef.current = false;
      }
    };
    const intervalo = window.setInterval(() => void consultar(), SEGUNDOS_ENTRE_CONSULTAS * 1000);
    return () => window.clearInterval(intervalo);
  }, [tiempoReal]);
}
