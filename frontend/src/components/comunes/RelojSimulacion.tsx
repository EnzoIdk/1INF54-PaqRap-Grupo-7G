import { useEffect, useState } from "react";
import { CalendarClock, Clock } from "lucide-react";
import { formatearTiempoReal } from "../../utils/formatters";
import { aceleracionOperacion, ahoraEnLima, formatearFechaHoraLima } from "../../utils/tiempoReal";
import "./RelojSimulacion.css";

interface RelojSimulacionProps {
  minutoSimulacionActual: number;
  segundosRealesTranscurridos: number;
  /** Minuto en que empezó la simulación: da el tiempo simulado transcurrido. */
  minutoInicio?: number;
  /** Año y mes del archivo de ventas: convierten el minuto en una fecha real. */
  anio?: number;
  mes?: number;
  /** Oculta el bloque de hora simulada y deja únicamente el bloque de la hora real (Lima). */
  soloHoraReal?: boolean;
}

const dos = (valor: number) => String(valor).padStart(2, "0");

/** Fecha y hora (al minuto) que corresponde a un minuto de simulación del mes. */
export function fechaSimulada(anio: number, mes: number, minuto: number): string {
  const fecha = new Date(Date.UTC(anio, mes - 1, 1) + Math.max(0, Math.floor(minuto)) * 60_000);
  return `${dos(fecha.getUTCDate())}/${dos(fecha.getUTCMonth() + 1)}/${fecha.getUTCFullYear()} ${dos(fecha.getUTCHours())}:${dos(fecha.getUTCMinutes())}`;
}

/** Fecha y hora (con segundos) que corresponde a un minuto de simulación del mes. */
export function fechaSimuladaConSegundos(anio: number, mes: number, minuto: number): string {
  const totalSegundos = Math.max(0, Math.round(minuto * 60));
  const fecha = new Date(Date.UTC(anio, mes - 1, 1) + totalSegundos * 1000);
  return `${dos(fecha.getUTCDate())}/${dos(fecha.getUTCMonth() + 1)}/${fecha.getUTCFullYear()} ${dos(fecha.getUTCHours())}:${dos(fecha.getUTCMinutes())}:${dos(fecha.getUTCSeconds())}`;
}

/** Duración en minutos como "2d 05h 30m". */
export function formatearDuracion(minutos: number): string {
  const total = Math.max(0, Math.floor(minutos));
  return `${Math.floor(total / 1440)}d ${dos(Math.floor((total % 1440) / 60))}h ${dos(total % 60)}m`;
}

/**
 * Los cuatro tiempos del mapa (rúbrica C12-C16, STD 2.6.2): la fecha y hora
 * que se está simulando, lo transcurrido de la simulación, la fecha y hora
 * actuales (hora de Lima) y el tiempo real transcurrido desde que empezó la
 * reproducción.
 */
const RelojSimulacion = ({
  minutoSimulacionActual,
  segundosRealesTranscurridos,
  minutoInicio = 0,
  anio,
  mes,
  soloHoraReal = false,
}: RelojSimulacionProps) => {
  const [ahora, setAhora] = useState(() => ahoraEnLima());
  const [aceleracion, setAceleracion] = useState(() => aceleracionOperacion());

  useEffect(() => {
    // En una demostración acelerada la hora avanza varios segundos por segundo: se refresca más seguido.
    const intervalo = window.setInterval(() => {
      setAhora(ahoraEnLima());
      setAceleracion(aceleracionOperacion());
    }, aceleracion > 1 ? 250 : 1000);
    return () => window.clearInterval(intervalo);
  }, [aceleracion]);

  const simulado = anio && mes ? fechaSimuladaConSegundos(anio, mes, minutoSimulacionActual) : "—";

  return (
    <div className="reloj" role="group" aria-label={soloHoraReal ? "Hora real de la operación" : "Tiempos de la simulación"}>
      {!soloHoraReal && (
        <div className="reloj__bloque">
          <CalendarClock size={16} aria-hidden className="reloj__icono" />
          <span>
            <span className="reloj__rotulo">Simulado</span>
            <span className="reloj__valor cifra">{simulado}</span>
            <span className="reloj__valor reloj__valor--chico cifra" title="Tiempo simulado transcurrido">
              + {formatearDuracion(minutoSimulacionActual - minutoInicio)} simulados
            </span>
          </span>
        </div>
      )}
      <div className="reloj__bloque reloj__bloque--real">
        <Clock size={16} aria-hidden className="reloj__icono" />
        <span>
          <span className="reloj__rotulo">
            Ahora (Lima)
            {aceleracion > 1 && (
              <span className="reloj__aceleracion" title="Demostración: el reloj de la operación corre acelerado">
                × {aceleracion}
              </span>
            )}
          </span>
          <span className="reloj__valor cifra">
            {formatearFechaHoraLima(ahora)}:{dos(ahora.segundo)}
          </span>
          <span className="reloj__valor reloj__valor--chico cifra" title="Tiempo real transcurrido desde que empezó la reproducción">
            + {formatearTiempoReal(segundosRealesTranscurridos)} reales
          </span>
        </span>
      </div>
    </div>
  );
};

export default RelojSimulacion;
