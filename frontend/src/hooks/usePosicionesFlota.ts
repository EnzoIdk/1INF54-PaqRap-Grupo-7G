import { useMemo } from "react";
import type { AlmacenDto, EjecucionDto, RutaDto, TipoUnidad, UnidadDto } from "../types/Experimentacion";
import type { EstadoPedidoVisual } from "../utils/constants";

/** Hacia donde avanza la unidad: este, oeste, norte o sur (las calles no tienen diagonales). */
export type Rumbo = "E" | "O" | "N" | "S";

/** Situacion de una unidad de transporte en un instante de la simulacion. */
export interface PosicionUnidad {
  codigoUnidad: string;
  tipoUnidad: TipoUnidad;
  /** Coordenadas interpoladas: pueden caer entre dos nodos de la reticula. */
  x: number;
  y: number;
  /** La unidad aun no ha salido del almacen. */
  enAlmacen: boolean;
  /** La unidad ya completo su ruta. */
  finalizada: boolean;
  /** La unidad esta detenida entregando un pedido. */
  entregando: boolean;
  /** La unidad esta en su tramo de retorno hacia un almacen para recargar. */
  retornando?: boolean;
  almacenDestino?: string;
  entregasHechas: number;
  entregasTotales: number;
  cargaRestante: number;
  cargaTotal: number;
  /** Paquetes que admite la unidad: con la carga a bordo da su ocupacion. */
  capacidad: number;
  /** Direccion del ultimo desplazamiento, para orientar el icono en el mapa. */
  rumbo: Rumbo;
  /** La unidad no tiene ninguna ruta asignada en esta ejecucion. */
  sinAsignacion?: boolean;
  /** Tramo del recorrido ya ejecutado, para dibujarlo en gris. */
  indiceNodoActual: number;
  /** Detenida por una avería: en el lugar donde falló o, en T2/T3, ya en el almacén central. */
  detenidaPorAveria?: "EN_EL_LUGAR" | "TRASLADADA";
  /** El conductor está en su hora de refrigerio (RF-26). */
  enRefrigerio?: boolean;
}

/** Situacion de un pedido en un instante de la simulacion. */
export interface EstadoPedidoEnMapa {
  codigoPedido: string;
  clienteId: string;
  x: number;
  y: number;
  cantidadProducto: number;
  plazoHoras: number;
  minutoRegistro: number;
  minutoLimite: number;
  minutoLlegada: number | null;
  codigoUnidad: string | null;
  estado: EstadoPedidoVisual;
  /** Llegó a su unidad por la reasignación de la carga de una unidad averiada (RF-43). */
  reasignado?: boolean;
  /** El plazo vence después de la ventana de simulación (en cola legítima para turnos posteriores). */
  fueraDeHorizonte?: boolean;
}

/**
 * Calcula donde esta cada unidad y en que estado esta cada pedido en el
 * minuto simulado que se pide.
 *
 * <p>La posicion se interpola entre los dos nodos del recorrido que rodean
 * ese minuto. Como el backend repite el nodo de cada parada -una vez con el
 * minuto de llegada y otra con el de salida- la unidad se queda quieta
 * durante la hora de entrega sin necesidad de ningun caso especial
 * (STD 2.6.4).</p>
 */
export function usePosicionesFlota(
  ejecucion: EjecucionDto | null,
  minutoActual: number,
  /**
   * Flota completa del escenario. Permite dibujar tambien las unidades que
   * no salieron -las averiadas y las que estan en mantenimiento- que si no,
   * desaparecerian del mapa justo cuando hay que verlas.
   */
  flota: UnidadDto[] = [],
  unidadesInmovilizadas: string[] = [],
  /** Almacenes del escenario: a donde se traslada una unidad con avería T2/T3. */
  almacenes: AlmacenDto[] = [],
): { unidades: PosicionUnidad[]; pedidos: EstadoPedidoEnMapa[] } {
  return useMemo(() => {
    if (!ejecucion) {
      return { unidades: [], pedidos: [] };
    }

    // Agrupar rutas por codigo de unidad para soportar simulacion de multiples turnos/dias
    const rutasPorUnidad = new Map<string, RutaDto[]>();
    ejecucion.rutas.forEach((ruta) => {
      const lista = rutasPorUnidad.get(ruta.codigoUnidad) ?? [];
      lista.push(ruta);
      rutasPorUnidad.set(ruta.codigoUnidad, lista);
    });

    const unidades: PosicionUnidad[] = [];
    rutasPorUnidad.forEach((rutas) => {
      rutas.sort((a, b) => a.minutoSalida - b.minutoSalida);

      const rutaActiva = rutas.find(
        (ruta) => minutoActual >= ruta.minutoSalida && minutoActual <= ruta.minutoFin,
      );

      // Tras una avería la unidad no sigue: queda donde falló y, en T2/T3, pasa al central.
      const anterior = [...rutas].reverse().find((ruta) => ruta.minutoFin < minutoActual);
      const siguiente = rutas.find((ruta) => minutoActual < ruta.minutoSalida);
      const averiaPrevia = !rutaActiva && anterior?.averia ? anterior.averia : null;

      if (rutaActiva) {
        unidades.push(calcularPosicion(rutaActiva, minutoActual));
      } else if (anterior && averiaPrevia && (!siguiente || minutoActual < siguiente.minutoSalida)) {
        const destino = almacenes.find((almacen) => almacen.codigo === averiaPrevia.almacenTraslado);
        const trasladada =
          destino && averiaPrevia.minutoTraslado !== null && averiaPrevia.minutoTraslado !== undefined
            ? minutoActual >= averiaPrevia.minutoTraslado
            : false;
        const posicion = calcularPosicion(anterior, minutoActual);
        unidades.push(
          trasladada && destino
            ? { ...posicion, x: destino.posX, y: destino.posY, enAlmacen: true, detenidaPorAveria: "TRASLADADA" }
            : { ...posicion, detenidaPorAveria: minutoActual < averiaPrevia.minutoDisponible ? "EN_EL_LUGAR" : undefined },
        );
      } else {
        const siguienteRuta = rutas.find((ruta) => minutoActual < ruta.minutoSalida);
        if (siguienteRuta) {
          unidades.push(calcularPosicion(siguienteRuta, minutoActual));
        } else {
          const ultimaRuta = rutas[rutas.length - 1];
          unidades.push(calcularPosicion(ultimaRuta, minutoActual));
        }
      }
    });

    // Hora de refrigerio del conductor: la pausa puede caer dentro de la ruta o al terminarla.
    const enRefrigerio = new Set(
      ejecucion.rutas
        .filter(
          (ruta) =>
            ruta.minutoInicioAlimentacion !== null &&
            ruta.minutoInicioAlimentacion !== undefined &&
            ruta.minutoFinAlimentacion !== null &&
            ruta.minutoFinAlimentacion !== undefined &&
            minutoActual >= ruta.minutoInicioAlimentacion &&
            minutoActual < ruta.minutoFinAlimentacion,
        )
        .map((ruta) => ruta.codigoUnidad),
    );
    unidades.forEach((unidad) => {
      if (enRefrigerio.has(unidad.codigoUnidad) && !unidad.detenidaPorAveria) {
        unidad.enRefrigerio = true;
      }
    });

    // Toda la flota aparece, aunque no tenga rutas: las averiadas o en
    // mantenimiento y tambien las que quedaron disponibles sin asignacion.
    const conRuta = new Set(unidades.map((unidad) => unidad.codigoUnidad));
    flota
      .filter((unidad) => !conRuta.has(unidad.codigo))
      .forEach((unidad) => {
        unidades.push({
          ...posicionInmovilizada(unidad),
          sinAsignacion: !unidadesInmovilizadas.includes(unidad.codigo),
        });
      });

    const pedidos: EstadoPedidoEnMapa[] = [];

    ejecucion.rutas.forEach((ruta) => {
      ruta.paradas.forEach((parada) => {
        const estado = estadoDeParada(
          parada.minutoRegistro,
          parada.minutoLlegada,
          parada.cumplePlazo,
          ruta.minutoSalida,
          minutoActual,
        );
        pedidos.push({
          reasignado: Boolean(parada.reasignado),
          codigoPedido: parada.codigoPedido,
          clienteId: parada.clienteId,
          x: parada.posX,
          y: parada.posY,
          cantidadProducto: parada.cantidadProducto,
          plazoHoras: parada.plazoHoras,
          minutoRegistro: parada.minutoRegistro,
          minutoLimite: parada.minutoLimite,
          minutoLlegada: parada.minutoLlegada,
          codigoUnidad: ruta.codigoUnidad,
          // Un pedido reasignado se resalta mientras sigue en camino (RF-43).
          estado: parada.reasignado && (estado === "ASIGNADO" || estado === "EN_RUTA") ? "REASIGNADO" : estado,
        });
      });
    });

    ejecucion.pedidosSinAtender.forEach((pedido) => {
      pedidos.push({
        codigoPedido: pedido.codigoPedido,
        clienteId: pedido.clienteId,
        x: pedido.posX,
        y: pedido.posY,
        cantidadProducto: pedido.cantidadProducto,
        plazoHoras: pedido.plazoHoras,
        minutoRegistro: pedido.minutoRegistro,
        minutoLimite: pedido.minutoLimite,
        minutoLlegada: null,
        codigoUnidad: null,
        fueraDeHorizonte: pedido.fueraDeHorizonte,
        estado:
          !pedido.fueraDeHorizonte && minutoActual > pedido.minutoLimite
            ? "INCUMPLIDO"
            : "PENDIENTE",
      });
    });

    // Un pedido que el cliente todavía no registró no existe para la operación: no se muestra.
    return { unidades, pedidos: pedidos.filter((pedido) => pedido.minutoRegistro <= minutoActual) };
  }, [ejecucion, minutoActual, flota, unidadesInmovilizadas, almacenes]);
}

/**
 * Una unidad averiada o en mantenimiento no recibe carga, asi que se
 * muestra detenida en el almacen desde el que habria salido.
 */
function posicionInmovilizada(unidad: UnidadDto): PosicionUnidad {
  return {
    codigoUnidad: unidad.codigo,
    tipoUnidad: unidad.tipoUnidad,
    x: unidad.posX,
    y: unidad.posY,
    enAlmacen: true,
    finalizada: false,
    entregando: false,
    retornando: false,
    entregasHechas: 0,
    entregasTotales: 0,
    cargaRestante: 0,
    cargaTotal: 0,
    capacidad: unidad.capacidad,
    rumbo: "E",
    indiceNodoActual: 0,
  };
}

function calcularPosicion(ruta: RutaDto, minutoActual: number): PosicionUnidad {
  const { recorrido, minutosPorNodo } = ruta;
  const entregasHechas = ruta.paradas.filter((parada) => parada.minutoSalida <= minutoActual).length;
  const cargaEntregada = ruta.paradas
    .filter((parada) => parada.minutoSalida <= minutoActual)
    .reduce((total, parada) => total + parada.cantidadProducto, 0);

  const base = {
    codigoUnidad: ruta.codigoUnidad,
    tipoUnidad: ruta.tipoUnidad,
    entregasHechas,
    entregasTotales: ruta.paradas.length,
    cargaRestante: ruta.cargaTotal - cargaEntregada,
    cargaTotal: ruta.cargaTotal,
    capacidad: ruta.capacidad,
    almacenDestino: ruta.almacenDestino ?? ruta.almacenOrigen,
  };

  if (recorrido.length === 0) {
    return { ...base, x: 0, y: 0, rumbo: "E", enAlmacen: true, finalizada: false, entregando: false, retornando: false, indiceNodoActual: 0 };
  }

  if (minutoActual <= minutosPorNodo[0]) {
    const [x, y] = recorrido[0];
    return { ...base, x, y, rumbo: rumboDesde(recorrido, 0), enAlmacen: true, finalizada: false, entregando: false, retornando: false, indiceNodoActual: 0 };
  }

  const ultimo = recorrido.length - 1;
  if (minutoActual >= minutosPorNodo[ultimo]) {
    const [x, y] = recorrido[ultimo];
    if (ruta.truncadaPorAveria || ruta.averia) {
      return {
        ...base,
        x,
        y,
        rumbo: rumboDesde(recorrido, ultimo - 1),
        enAlmacen: false,
        finalizada: false,
        entregando: false,
        retornando: false,
        indiceNodoActual: ultimo,
      };
    }
    // Una vez concluido el recorrido, la unidad permanece en el almacen de destino
    return { ...base, x, y, rumbo: rumboDesde(recorrido, ultimo - 1), enAlmacen: true, finalizada: true, entregando: false, retornando: false, indiceNodoActual: ultimo };
  }

  const indice = buscarTramo(minutosPorNodo, minutoActual);
  const minutoDesde = minutosPorNodo[indice];
  const minutoHasta = minutosPorNodo[indice + 1];
  const [xDesde, yDesde] = recorrido[indice];
  const [xHasta, yHasta] = recorrido[indice + 1];

  const duracion = minutoHasta - minutoDesde;
  const avance = duracion > 0 ? (minutoActual - minutoDesde) / duracion : 1;

  const minutoInicioRetorno = ruta.minutoInicioRetorno ?? ruta.minutoFin;
  const retornando = minutoActual >= minutoInicioRetorno && minutoActual < ruta.minutoFin;

  // Nodo repetido: la unidad esta detenida entregando en el domicilio (solo durante la fase de entregas)
  const entregando = !retornando && xDesde === xHasta && yDesde === yHasta;

  return {
    ...base,
    x: xDesde + (xHasta - xDesde) * avance,
    y: yDesde + (yHasta - yDesde) * avance,
    rumbo: rumboDesde(recorrido, indice),
    enAlmacen: false,
    finalizada: false,
    entregando,
    retornando,
    indiceNodoActual: indice,
  };
}

/**
 * Rumbo del tramo que empieza en el nodo indicado. Si la unidad esta quieta
 * (nodo repetido: entrega, pausa o espera) conserva el rumbo con el que
 * llego; antes de moverse por primera vez, el del primer tramo que recorrera.
 */
function rumboDesde(recorrido: [number, number][], indice: number): Rumbo {
  for (let i = Math.min(indice, recorrido.length - 2); i >= 0; i--) {
    const rumbo = rumboEntre(recorrido[i], recorrido[i + 1]);
    if (rumbo) {
      return rumbo;
    }
  }
  for (let i = Math.max(0, indice + 1); i < recorrido.length - 1; i++) {
    const rumbo = rumboEntre(recorrido[i], recorrido[i + 1]);
    if (rumbo) {
      return rumbo;
    }
  }
  return "E";
}

function rumboEntre(desde: [number, number], hasta: [number, number]): Rumbo | null {
  const dx = hasta[0] - desde[0];
  const dy = hasta[1] - desde[1];
  if (dx === 0 && dy === 0) {
    return null;
  }
  if (Math.abs(dx) >= Math.abs(dy)) {
    return dx > 0 ? "E" : "O";
  }
  return dy > 0 ? "N" : "S";
}

/** Busqueda binaria del tramo que contiene al minuto pedido. */
function buscarTramo(minutos: number[], minutoActual: number): number {
  let inferior = 0;
  let superior = minutos.length - 1;

  while (superior - inferior > 1) {
    const medio = Math.floor((inferior + superior) / 2);
    if (minutos[medio] <= minutoActual) {
      inferior = medio;
    } else {
      superior = medio;
    }
  }
  return inferior;
}

/**
 * Estado visual de un pedido asignado: pasa de asignado a en ruta cuando la
 * unidad sale del almacen, y a entregado -o incumplido- cuando llega
 * (STD 2.1).
 */
function estadoDeParada(
  minutoRegistro: number,
  minutoLlegada: number,
  cumplePlazo: boolean,
  minutoSalidaUnidad: number,
  minutoActual: number,
): EstadoPedidoVisual {
  if (minutoActual >= minutoLlegada) {
    return cumplePlazo ? "ENTREGADO" : "INCUMPLIDO";
  }
  if (minutoActual >= minutoSalidaUnidad) {
    return "EN_RUTA";
  }
  return minutoActual >= minutoRegistro ? "ASIGNADO" : "PENDIENTE";
}
