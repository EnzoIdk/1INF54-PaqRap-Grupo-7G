import { memo } from "react";
import type { AlmacenDto } from "../../types/Experimentacion";
import { calcularSemaforoAlmacen } from "../../hooks/useSemaforoAlmacen";
import { ETIQUETA_NIVEL } from "../../utils/semaforo";
import type { EscalaMapa } from "../../utils/coordenadas";

interface CapaAlmacenesProps {
  almacenes: AlmacenDto[];
  escala: EscalaMapa;
  umbralAmbarPorcentaje: number;
  umbralRojoPorcentaje: number;
  almacenEnfocado?: string | null;
  /** Clic sobre un almacén: lo muestra en el panel (rúbrica F05, vuelta). */
  onSeleccionar?: (codigoAlmacen: string | null) => void;
}

/** Los almacenes son bastante más grandes que los vehículos para distinguirlos de un vistazo (C18). */
const LADO_CENTRAL = 40;
const LADO_INTERMEDIO = 34;
/** Separación entre el ícono y el centro del trazo del anillo de semáforo, y su grosor. */
const SEPARACION_ANILLO = 3.5;
const GROSOR_ANILLO = 4;
/** Avance de un carácter de la fuente monoespaciada a 10 px y margen lateral de la pastilla de stock. */
const ANCHO_CARACTER_PASTILLA = 6.2;
const MARGEN_PASTILLA = 7;
const ALTO_PASTILLA = 16;

/**
 * Almacenes sobre el mapa (STD 2.6.3): el central en azul oscuro y los
 * intermedios con el semáforo + vacío de su stock (C21) y la cifra de
 * unidades disponibles siempre visible (C22).
 */
const CapaAlmacenes = ({
  almacenes,
  escala,
  umbralAmbarPorcentaje,
  umbralRojoPorcentaje,
  almacenEnfocado = null,
  onSeleccionar,
}: CapaAlmacenesProps) => (
  <g>
    {almacenes.map((almacen) => (
      <MarcadorAlmacen
        key={almacen.codigo}
        almacen={almacen}
        escala={escala}
        umbralAmbarPorcentaje={umbralAmbarPorcentaje}
        umbralRojoPorcentaje={umbralRojoPorcentaje}
        enfocado={almacenEnfocado === almacen.codigo}
        atenuado={almacenEnfocado !== null && almacenEnfocado !== almacen.codigo}
        onSeleccionar={onSeleccionar}
      />
    ))}
  </g>
);

interface MarcadorProps {
  almacen: AlmacenDto;
  escala: EscalaMapa;
  umbralAmbarPorcentaje: number;
  umbralRojoPorcentaje: number;
  enfocado: boolean;
  atenuado: boolean;
  onSeleccionar?: (codigoAlmacen: string | null) => void;
}

const MarcadorAlmacen = ({
  almacen,
  escala,
  umbralAmbarPorcentaje,
  umbralRojoPorcentaje,
  enfocado,
  atenuado,
  onSeleccionar,
}: MarcadorProps) => {
  const esCentral = almacen.tipo === "CENTRAL";
  const lado = esCentral ? LADO_CENTRAL : LADO_INTERMEDIO;
  const cx = escala.aX(almacen.posX);
  const cy = escala.aY(almacen.posY);
  const semaforo = calcularSemaforoAlmacen(almacen.stockActual, almacen.stockMaximo, {
    umbralAmbarPorcentaje,
    umbralRojoPorcentaje,
  });

  return (
    <g
      className="mapa__almacen"
      opacity={atenuado ? 0.45 : 1}
      onClick={(evento) => {
        evento.stopPropagation();
        onSeleccionar?.(enfocado ? null : almacen.codigo);
      }}
    >
      {enfocado && (
        <rect
          x={cx - lado / 2 - 6}
          y={cy - lado / 2 - 6}
          width={lado + 12}
          height={lado + 12}
          rx={8}
          fill="var(--color-azul-suave)"
          stroke="var(--color-azul-accion)"
          strokeWidth={2}
        />
      )}
      {/* Semáforo + vacío del stock: anillo pegado al almacén, visible de lejos. */}
      {!esCentral && (
        <rect
          x={cx - lado / 2 - SEPARACION_ANILLO}
          y={cy - lado / 2 - SEPARACION_ANILLO}
          width={lado + SEPARACION_ANILLO * 2}
          height={lado + SEPARACION_ANILLO * 2}
          rx={8}
          fill="none"
          stroke={semaforo.colorCss}
          strokeWidth={GROSOR_ANILLO}
          strokeDasharray={semaforo.color === "VACIO" ? "6 4" : undefined}
        />
      )}
      <rect
        x={cx - lado / 2}
        y={cy - lado / 2}
        width={lado}
        height={lado}
        rx={6}
        fill={esCentral ? "var(--color-azul-paqrap)" : "var(--color-azul-accion)"}
        stroke="var(--color-fondo)"
        strokeWidth={esCentral ? 0 : 2}
      />
      {/* Nave con techo a dos aguas y portón: un almacén, no una casa. */}
      <path
        d={`M ${cx - lado * 0.3} ${cy + lado * 0.28}
            L ${cx - lado * 0.3} ${cy - lado * 0.04}
            L ${cx} ${cy - lado * 0.28}
            L ${cx + lado * 0.3} ${cy - lado * 0.04}
            L ${cx + lado * 0.3} ${cy + lado * 0.28} Z
            M ${cx - lado * 0.13} ${cy + lado * 0.28}
            L ${cx - lado * 0.13} ${cy + lado * 0.06}
            L ${cx + lado * 0.13} ${cy + lado * 0.06}
            L ${cx + lado * 0.13} ${cy + lado * 0.28}`}
        fill="none"
        stroke="var(--color-texto-sobre-color)"
        strokeWidth={2}
        strokeLinejoin="round"
      />
      {esCentral ? (
        <text x={cx} y={cy + lado / 2 + 13} className="mapa__etiqueta-almacen">
          Central · ∞
        </text>
      ) : (
        <PastillaStock
          texto={`${almacen.stockActual} u · ${Math.round(semaforo.porcentajeDisponible * 100)}%`}
          cx={cx}
          y={cy + lado / 2 + SEPARACION_ANILLO + GROSOR_ANILLO / 2 + 4}
          color={semaforo.colorCss}
        />
      )}
      <title>
        {`${almacen.codigo} (${almacen.posX}, ${almacen.posY})\n` +
          (esCentral
            ? "Almacén central · inventario permanentemente abastecido"
            : `${almacen.stockActual} / ${almacen.stockMaximo} u disponibles · semáforo ${ETIQUETA_NIVEL[semaforo.color].toLowerCase()}`) +
          "\nClic para ver su detalle en el panel"}
      </title>
    </g>
  );
};

/**
 * Stock disponible sobre una pastilla del color del semáforo. El ancho sale
 * del largo del texto, así cifras de cuatro dígitos o el 100 % no se salen
 * del rectángulo, y el texto queda centrado en ambos ejes.
 */
const PastillaStock = ({ texto, cx, y, color }: { texto: string; cx: number; y: number; color: string }) => {
  const ancho = texto.length * ANCHO_CARACTER_PASTILLA + MARGEN_PASTILLA * 2;
  return (
    <g className="mapa__pastilla-almacen">
      <rect x={cx - ancho / 2} y={y} width={ancho} height={ALTO_PASTILLA} rx={ALTO_PASTILLA / 2} fill={color} />
      <text x={cx} y={y + ALTO_PASTILLA / 2} dominantBaseline="central">
        {texto}
      </text>
    </g>
  );
};

export default memo(CapaAlmacenes);
