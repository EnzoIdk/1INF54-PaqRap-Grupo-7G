import { memo } from "react";
import type { EventoAveriaDto } from "../../types/Experimentacion";
import type { EscalaMapa } from "../../utils/coordenadas";
import { COLOR_TIPO_AVERIA } from "../../utils/averias";

interface CapaLugaresAveriaProps {
  eventos: EventoAveriaDto[];
  escala: EscalaMapa;
  minutoActual: number;
}

/**
 * Marca el punto de la ciudad donde una unidad se averió en plena ruta,
 * mientras dure la avería: un triángulo de aviso del color del tipo con el
 * código de la unidad. Sigue visible aunque la unidad ya haya pasado al
 * almacén central (T2/T3), para que se entienda dónde ocurrió.
 */
const CapaLugaresAveria = ({ eventos, escala, minutoActual }: CapaLugaresAveriaProps) => (
  <g pointerEvents="none">
    {eventos
      .filter((evento) => evento.enRuta && minutoActual >= evento.minuto && minutoActual < evento.minutoDisponible)
      .map((evento) => {
        const x = escala.aX(evento.posX);
        const y = escala.aY(evento.posY);
        return (
          <g key={`${evento.codigoUnidad}-${evento.minuto}`} className="mapa__lugar-averia">
            <path
              d={`M ${x} ${y - 9} L ${x + 9} ${y + 7} L ${x - 9} ${y + 7} Z`}
              fill={COLOR_TIPO_AVERIA[evento.tipo]}
            />
            <text x={x} y={y + 5} style={{ fill: "#ffffff", stroke: "none" }}>
              !
            </text>
            <text x={x} y={y + 20}>
              {evento.codigoUnidad}
            </text>
          </g>
        );
      })}
  </g>
);

export default memo(CapaLugaresAveria);
