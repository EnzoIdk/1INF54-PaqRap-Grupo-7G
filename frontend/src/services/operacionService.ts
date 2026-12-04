import axios from "axios";
import { API_BASE_URL } from "../utils/constants";
import type { AlgoritmoSolicitado } from "../types/Experimentacion";
import type {
  OperacionResponse,
  PedidoOperacionDto,
  RegistrarPedidoEnLinea,
  ResultadoCargaPedidos,
} from "../types/Operacion";
import type { ResultadoSubida } from "./experimentacionService";
import { sincronizarConServidor } from "../utils/tiempoReal";

function sincronizar<T extends OperacionResponse | null>(respuesta: T): T {
  if (respuesta) {
    sincronizarConServidor(respuesta.ahoraEpochMs, respuesta.inicioMesEpochMs, respuesta.aceleracion ?? 1);
  }
  return respuesta;
}

/**
 * Cliente HTTP de la operación día a día compartida: el registro de pedidos
 * en línea y el plan vigente que se dibuja en el mapa (RF-44).
 */
export const operacionService = {
  /** Estado vigente; `null` si el servidor no tiene cambios respecto de `version`. */
  async estado(version?: number | null): Promise<OperacionResponse | null> {
    const respuesta = await axios.get<OperacionResponse>(`${API_BASE_URL}/operacion`, {
      params: version !== undefined && version !== null ? { version } : undefined,
      validateStatus: (estado) => estado === 200 || estado === 204,
    });
    return sincronizar(respuesta.status === 204 ? null : respuesta.data);
  },

  async pedidos(): Promise<OperacionResponse> {
    const respuesta = await axios.get<OperacionResponse>(`${API_BASE_URL}/operacion/pedidos`);
    return sincronizar(respuesta.data);
  },

  async registrar(pedido: RegistrarPedidoEnLinea): Promise<PedidoOperacionDto> {
    const respuesta = await axios.post<PedidoOperacionDto>(`${API_BASE_URL}/operacion/pedidos`, pedido);
    return respuesta.data;
  },

  async registrarArchivo(archivo: File): Promise<ResultadoCargaPedidos> {
    const formulario = new FormData();
    formulario.append("archivo", archivo);
    const respuesta = await axios.post<ResultadoCargaPedidos>(`${API_BASE_URL}/operacion/pedidos/archivo`, formulario);
    return respuesta.data;
  },

  async replanificar(algoritmo?: AlgoritmoSolicitado): Promise<OperacionResponse> {
    const respuesta = await axios.post<OperacionResponse>(`${API_BASE_URL}/operacion/replanificar`, null, {
      params: algoritmo ? { algoritmo } : undefined,
    });
    return sincronizar(respuesta.data);
  },

  async registrarBloqueo(linea: string, anio?: number, mes?: number): Promise<ResultadoSubida> {
    const respuesta = await axios.post<ResultadoSubida>(`${API_BASE_URL}/operacion/bloqueos`, { linea, anio, mes });
    return respuesta.data;
  },

  async reiniciar(): Promise<OperacionResponse> {
    const respuesta = await axios.delete<OperacionResponse>(`${API_BASE_URL}/admin/operacion`);
    return sincronizar(respuesta.data);
  },

  /** Demostración grabada: limpia la operación y acelera su reloj (solo administrador). */
  async iniciarDemostracion(aceleracion: number): Promise<OperacionResponse> {
    const respuesta = await axios.post<OperacionResponse>(`${API_BASE_URL}/admin/operacion/demostracion`, null, {
      params: { aceleracion },
    });
    return sincronizar(respuesta.data);
  },

  /** Termina la demostración: vuelve la hora real y la operación queda limpia. */
  async terminarDemostracion(): Promise<OperacionResponse> {
    const respuesta = await axios.delete<OperacionResponse>(`${API_BASE_URL}/admin/operacion/demostracion`);
    return sincronizar(respuesta.data);
  },
};
