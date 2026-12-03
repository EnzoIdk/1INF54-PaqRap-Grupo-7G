import { memo } from "react";
import type { RutaDto } from "../../types/Experimentacion";
import type { PosicionUnidad } from "../../hooks/usePosicionesFlota";
import { COLOR_TIPO_UNIDAD } from "../../utils/constants";
import type { EscalaMapa } from "../../utils/coordenadas";

interface CapaRutasProps {
  rutas: RutaDto[];
  posiciones: PosicionUnidad[];
  escala: EscalaMapa;
  /** Cuando hay una unidad enfocada, las demas rutas se atenuan. */
  unidadEnfocada: string | null;
  minutoActual?: number;
  /** Dibuja tambien, en trazo discontinuo, las rutas que aun no salen del almacen. */
  mostrarProgramadas?: boolean;
}

/** Minutos que una ruta ya terminada sigue visible, desvaneciendose. */
const MINUTOS_ESTELA = 20;

/**
 * Rutas sobre la reticula. Una ruta aparece recien cuando su unidad sale
 * del almacen y desaparece al terminar: asi el mapa muestra lo que esta
 * pasando y no todo el plan del dia encima (observacion del docente).
 *
 * - Lo pendiente va en el color de la unidad; lo ya recorrido, en gris; el
 *   regreso al almacen, en verde.
 * - Una ruta de rescate (pedidos reasignados por una averia) va en naranja
 *   discontinuo y mas gruesa.
 * - La unidad seleccionada muestra tambien su proxima ruta, como avance.
 * - Con «mostrar programadas», el resto del plan aparece tenue y discontinuo.
 */
const CapaRutas = ({ rutas, posiciones, escala, unidadEnfocada, minutoActual, mostrarProgramadas = false }: CapaRutasProps) => {
  const proximaDeEnfocada =
    unidadEnfocada && minutoActual !== undefined
      ? rutas
          .filter((ruta) => ruta.codigoUnidad === unidadEnfocada && ruta.minutoSalida > minutoActual)
          .sort((a, b) => a.minutoSalida - b.minutoSalida)[0]
      : undefined;

  const rutasVisibles = rutas.filter((ruta) => {
    if (minutoActual === undefined) {
      return true;
    }
    const enCurso = minutoActual >= ruta.minutoSalida && minutoActual <= ruta.minutoFin;
    const estela = minutoActual > ruta.minutoFin && minutoActual - ruta.minutoFin <= MINUTOS_ESTELA;
    const programada = minutoActual < ruta.minutoSalida;
    return enCurso || estela || ruta === proximaDeEnfocada || (mostrarProgramadas && programada);
  });

  return (
    <g>
      {rutasVisibles.map((ruta) => {
        const posicion = posiciones.find((candidata) => candidata.codigoUnidad === ruta.codigoUnidad);
        const atenuada = unidadEnfocada !== null && unidadEnfocada !== ruta.codigoUnidad;
        const recorrido = ruta.recorrido.map(([x, y]) => `${escala.aX(x)},${escala.aY(y)}`);
        const colorPendiente = ruta.rescate ? "var(--color-ruta-rescate)" : COLOR_TIPO_UNIDAD[ruta.tipoUnidad];
        const grosor = ruta.rescate ? 3 : 2;
        const trazoPendiente = ruta.rescate ? "7 4" : undefined;

        // Programada: todavia no sale. Se dibuja completa, discontinua y tenue.
        if (minutoActual !== undefined && minutoActual < ruta.minutoSalida) {
          return (
            <polyline
              key={`${ruta.codigoUnidad}-${ruta.minutoSalida}`}
              points={recorrido.join(" ")}
              fill="none"
              stroke={colorPendiente}
              strokeWidth={1.5}
              strokeDasharray="3 4"
              strokeLinejoin="round"
              opacity={atenuada ? 0.12 : ruta === proximaDeEnfocada ? 0.75 : 0.4}
            />
          );
        }

        // Terminada hace poco: solo la estela gris, desvaneciendose.
        if (minutoActual !== undefined && minutoActual > ruta.minutoFin) {
          const desvanecido = 1 - (minutoActual - ruta.minutoFin) / MINUTOS_ESTELA;
          return (
            <polyline
              key={`${ruta.codigoUnidad}-${ruta.minutoSalida}`}
              points={recorrido.join(" ")}
              fill="none"
              stroke="var(--color-ruta-recorrida)"
              strokeWidth={2}
              strokeLinejoin="round"
              opacity={(atenuada ? 0.18 : 0.8) * Math.max(0.1, desvanecido)}
            />
          );
        }

        const minutoInicioRetorno = ruta.minutoInicioRetorno ?? ruta.minutoFin;
        let indiceRetorno = ruta.minutosPorNodo.lastIndexOf(minutoInicioRetorno);
        if (indiceRetorno === -1) {
          indiceRetorno = ruta.minutosPorNodo.findIndex((m) => m >= minutoInicioRetorno);
        }
        if (indiceRetorno === -1) {
          indiceRetorno = ruta.recorrido.length - 1;
        }

        const corte = posicion?.indiceNodoActual ?? 0;
        const puntoActual = posicion ? `${escala.aX(posicion.x)},${escala.aY(posicion.y)}` : null;
        const yaRecorrido = recorrido.slice(0, corte + 1).concat(puntoActual ? [puntoActual] : []);
        let pendienteEntrega: string[] = [];
        let pendienteRetorno: string[] = [];
        if (corte < indiceRetorno) {
          pendienteEntrega = (puntoActual ? [puntoActual] : []).concat(recorrido.slice(corte + 1, indiceRetorno + 1));
          pendienteRetorno = recorrido.slice(indiceRetorno);
        } else {
          pendienteRetorno = (puntoActual ? [puntoActual] : []).concat(recorrido.slice(corte + 1));
        }

        return (
          <g key={`${ruta.codigoUnidad}-${ruta.minutoSalida}`} opacity={atenuada ? 0.18 : 1}>
            {yaRecorrido.length > 1 && (
              <polyline
                points={yaRecorrido.join(" ")}
                fill="none"
                stroke="var(--color-ruta-recorrida)"
                strokeWidth={2}
                strokeLinejoin="round"
                strokeLinecap="round"
              />
            )}
            {pendienteEntrega.length > 1 && (
              <polyline
                points={pendienteEntrega.join(" ")}
                fill="none"
                stroke={colorPendiente}
                strokeWidth={grosor}
                strokeDasharray={trazoPendiente}
                strokeLinejoin="round"
                strokeLinecap="round"
              />
            )}
            {pendienteRetorno.length > 1 && (
              <polyline
                points={pendienteRetorno.join(" ")}
                fill="none"
                stroke="var(--color-ruta-retorno)"
                strokeWidth={2.5}
                strokeLinejoin="round"
                strokeLinecap="round"
              />
            )}
          </g>
        );
      })}
    </g>
  );
};

export default memo(CapaRutas);
