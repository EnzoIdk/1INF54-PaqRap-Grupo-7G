import type { RutaDto, TipoUnidad, UnidadDto } from "../types/Experimentacion";
import { ETIQUETA_TIPO_UNIDAD } from "./constants";

/** Distancia típica de un cliente a su almacén más cercano, para traducir velocidad en tiempo. */
const KM_REFERENCIA = 15;

export interface PerfilTipoUnidad {
  tipo: TipoUnidad;
  unidades: number;
  usadas: number;
  capacidad: number;
  velocidadKmh: number;
  costoKm: number;
  /** Costo de llevar un paquete un kilómetro con la unidad llena. */
  costoPaqueteKm: number;
  /** Minutos para recorrer {@link KM_REFERENCIA} km. */
  minutosReferencia: number;
}

/** Capacidad, velocidad, costo por paquete-km y uso de cada tipo de unidad en una ejecución. */
export function perfilesDeFlota(flota: UnidadDto[], rutas: RutaDto[]): PerfilTipoUnidad[] {
  const tipos: TipoUnidad[] = ["AUTO", "MOTO", "BICICLETA"];
  return tipos
    .map((tipo) => {
      const delTipo = flota.filter((unidad) => unidad.tipoUnidad === tipo);
      const muestra = delTipo[0];
      const usadas = new Set(rutas.filter((ruta) => ruta.tipoUnidad === tipo).map((ruta) => ruta.codigoUnidad)).size;
      return {
        tipo,
        unidades: delTipo.length,
        usadas,
        capacidad: muestra?.capacidad ?? 0,
        velocidadKmh: muestra?.velocidadKmh ?? 0,
        costoKm: muestra?.costoKm ?? 0,
        costoPaqueteKm: muestra && muestra.capacidad > 0 ? muestra.costoKm / muestra.capacidad : 0,
        minutosReferencia: muestra && muestra.velocidadKmh > 0 ? Math.round((KM_REFERENCIA / muestra.velocidadKmh) * 60) : 0,
      };
    })
    .filter((perfil) => perfil.unidades > 0);
}

/**
 * Por qué un tipo de unidad sale poco o nada (observación del docente sobre
 * las bicicletas): el planificador minimiza el costo cumpliendo el plazo, y
 * una unidad chica y lenta cuesta más por paquete y tarda más en llegar.
 */
export function motivoPocoUso(perfil: PerfilTipoUnidad, perfiles: PerfilTipoUnidad[]): string {
  const masBarato = [...perfiles].sort((a, b) => a.costoPaqueteKm - b.costoPaqueteKm)[0];
  const nombre = ETIQUETA_TIPO_UNIDAD[perfil.tipo].toLowerCase();
  const comparacion =
    masBarato && masBarato.tipo !== perfil.tipo
      ? `cada paquete cuesta S/ ${perfil.costoPaqueteKm.toFixed(2)} por km, frente a S/ ${masBarato.costoPaqueteKm.toFixed(2)} en ${ETIQUETA_TIPO_UNIDAD[masBarato.tipo].toLowerCase()}`
      : `cada paquete cuesta S/ ${perfil.costoPaqueteKm.toFixed(2)} por km`;
  return (
    `Con ${perfil.capacidad} paquetes y ${perfil.velocidadKmh} km/h, ${comparacion}, y un cliente a ${KM_REFERENCIA} km ` +
    `le toma ${perfil.minutosReferencia} min de ida. El planificador minimiza el costo cumpliendo cada plazo, así que ` +
    `prefiere unidades más grandes y rápidas y deja la ${nombre} como reserva para picos de demanda, averías o entregas cercanas.`
  );
}
