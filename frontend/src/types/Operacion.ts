import type { ExperimentacionResponse } from "./Experimentacion";

/** Unidad en ruta que cambió de destino para atender pedidos más prioritarios. */
export interface CambioDestinoDto {
  codigoUnidad: string;
  minuto: number;
  posX: number;
  posY: number;
  pedidosNuevos: string[];
  pedidosRetirados: string[];
}

export type EstadoPedidoOperacion = "PENDIENTE" | "PROGRAMADO" | "EN_RUTA" | "ENTREGADO";

/** Pedido registrado en línea en la operación día a día. */
export interface PedidoOperacionDto {
  id: number;
  codigo: string;
  clienteId: string;
  posX: number;
  posY: number;
  cantidadProducto: number;
  plazoHoras: number;
  registradoEpochMs: number;
  minutoRegistro: number;
  minutoLimite: number;
  estado: EstadoPedidoOperacion;
  minutoEntregaEstimada: number | null;
  atrasado: boolean;
  partes: number;
  partesEntregadas: number;
  unidades: string[];
  registradoPor: string | null;
}

/** Estado de la operación día a día, compartido por todos los usuarios. */
export interface OperacionResponse {
  version: number;
  ahoraEpochMs: number;
  inicioMesEpochMs: number;
  algoritmo: "IACO" | "AGAESTW";
  replanificando: boolean;
  minutoUltimaReplanificacion: number;
  corrida: ExperimentacionResponse | null;
  cambiosDestino: CambioDestinoDto[];
  pedidos: PedidoOperacionDto[];
  /** Veces que el reloj corre más rápido que el real: 1 salvo en una demostración grabada. */
  aceleracion?: number;
}

export interface RegistrarPedidoEnLinea {
  clienteId: string;
  posX: number;
  posY: number;
  cantidadProducto: number;
  plazoHoras: number;
}

export interface ResultadoCargaPedidos {
  lineasLeidas: number;
  pedidosRegistrados: number;
  codigos: string[];
  rechazos: string[];
}
