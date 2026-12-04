import { useSimulacionStore } from "../store/simulacionStore";
import { operacionService } from "../services/operacionService";
import { experimentacionService } from "../services/experimentacionService";
import type { ConjuntoDatos, ParametrosColapso } from "../types/Experimentacion";
import { Piloto, boton, campo, conTexto, elemento } from "./piloto";

/**
 * Guiones de los tres videos del curso. Cada uno arranca desde un estado
 * limpio y recorre la aplicación como lo haría el equipo, con la duración
 * pensada para cada video (2, 3 y 2 minutos más el tiempo de cálculo, que se
 * recorta en la edición). Los bloques coinciden con demo/GUION-VIDEOS.md.
 */

const MINUTOS_POR_DIA = 1440;
const CLAVE_PARAMETROS = "paqrap.grabacion.parametrosOriginales";

export const BLOQUEO_PRUEBA = "01d01h10m-31d23h40m:23,17,28,17";

/** Ronda 1: 16 pedidos de 90 u a 36 h en (62–69, 47/49). */
export const RONDA_1 = [47, 49].flatMap((y, fila) =>
  Array.from({ length: 8 }, (_, i) => `${62 + i},${y},c${String(fila * 8 + i + 1).padStart(4, "0")},90,36`),
);

/** Ronda 2: 16 pedidos de 70 u a 4 h en (1–8, 47/49). */
export const RONDA_2 = [47, 49].flatMap((y, fila) =>
  Array.from({ length: 8 }, (_, i) => `${1 + i},${y},c${String(17 + fila * 8 + i).padStart(4, "0")},70,4`),
);

const velocidad = () => elemento<HTMLSelectElement>('select[aria-label="Minutos simulados por segundo real"]');
const reproducir = () => elemento('button[aria-label="Reanudar la simulación"]');
const pausar = () => elemento('button[aria-label="Pausar la simulación"]');
const estado = () => useSimulacionStore.getState();

/**
 * Abre un panel de monitoreo. Al entrar a una pantalla los paneles están
 * contraídos: se usa el botón del riel; si ya están abiertos, la pestaña.
 */
async function abrirPanel(piloto: Piloto, panel: "Alertas" | "Pedidos" | "Flota" | "Almacenes") {
  const riel = () => elemento(`.centro-control__riel button[aria-label^="${panel}"]`);
  const pestana = () => (panel === "Alertas" ? elemento(".panel-alertas") : conTexto('[role="tab"]', panel));
  // La pantalla puede tardar un instante en montar el riel o los paneles.
  const objetivo = await piloto.esperarA(() => riel() ?? pestana(), 20_000, `el panel ${panel}`);
  if (objetivo.matches("button")) {
    await piloto.clic(objetivo, `el panel ${panel}`);
  }
  await piloto.esperar(400);
}

// ------------------------------------------------------------------ preparación

/** Si quedó una demostración del día a día, vuelve la hora real y los parámetros originales. */
export async function restaurarOperacionReal(): Promise<void> {
  const vigente = await operacionService.pedidos();
  if ((vigente.aceleracion ?? 1) > 1) {
    await operacionService.terminarDemostracion();
  }
  const guardados = localStorage.getItem(CLAVE_PARAMETROS);
  if (guardados) {
    const { flota, almacen } = JSON.parse(guardados) as { flota: Record<string, number>; almacen: Record<string, number> };
    await experimentacionService.actualizarParametros(flota, almacen);
    localStorage.removeItem(CLAVE_PARAMETROS);
  }
}

export function hayDemostracionPendiente(): boolean {
  return localStorage.getItem(CLAVE_PARAMETROS) !== null;
}

async function guardarParametrosOriginales() {
  if (localStorage.getItem(CLAVE_PARAMETROS)) {
    return;
  }
  const vigentes = await experimentacionService.obtenerParametros();
  localStorage.setItem(CLAVE_PARAMETROS, JSON.stringify({ flota: vigentes.flota, almacen: vigentes.almacen }));
}

function elegirMes(conjuntos: ConjuntoDatos[], preferidos: string[]): string {
  const disponibles = conjuntos.map((conjunto) => conjunto.archivoVentas);
  const elegido = preferidos.find((archivo) => disponibles.includes(archivo)) ?? disponibles[0];
  if (!elegido) {
    throw new Error("No hay archivos de ventas cargados en el servidor.");
  }
  return elegido;
}

/** Inicio común de los videos: día 1, primer turno a las 07:00, I-ACO y sin averías programadas. */
const INICIO_VIDEO = {
  diaInicio: 1,
  horaInicio: 7,
  minutoDeInicio: 0,
  segundoDeInicio: 0,
  horaPersonalizada: false,
  algoritmo: "IACO" as const,
  averias: [],
};

function parametrosColapsoDelVideo(): ParametrosColapso {
  return { ...estado().parametrosColapso, ...INICIO_VIDEO, pedidosAdicionales: [] };
}

const MESES_SEMANAL = ["ventas.202606.txt", "ventas.202601.txt", "ventas.202607.txt"];

/**
 * Elige, sin mostrarlo, el mes del video semanal: el primero cuya semana
 * (día 1, 07:00) se atiende completa, sin pedidos sin unidad ni multas.
 */
export async function buscarMesSemanal(conjuntos: ConjuntoDatos[]): Promise<string> {
  const disponibles = conjuntos.map((conjunto) => conjunto.archivoVentas);
  const base = { ...estado().parametros5D, ...INICIO_VIDEO, pedidosAdicionales: [] };
  for (const archivo of MESES_SEMANAL.filter((candidato) => disponibles.includes(candidato))) {
    const resultado = await experimentacionService.ejecutarCincoDias({ ...base, archivoVentas: archivo });
    const metricas = resultado.ejecuciones[0]?.metricas;
    if (metricas && metricas.pedidosSinAtender === 0 && metricas.multas === 0 && metricas.entregasFueraDePlazo === 0) {
      return archivo;
    }
  }
  return elegirMes(conjuntos, MESES_SEMANAL);
}

export interface MesColapso {
  archivoVentas: string;
  minutoColapso: number;
  fechaHoraColapso: string;
}

/**
 * Busca, sin mostrarlo, un mes cuyo colapso llegue a partir del tercer día:
 * el video necesita mostrar el día previo al colapso. Usa la configuración
 * vigente del servidor, así que la fecha es la misma que se verá al grabar.
 */
export async function buscarMesColapso(
  conjuntos: ConjuntoDatos[],
  alAvanzar: (texto: string) => void,
): Promise<MesColapso | null> {
  const preferidos = ["ventas.202608.txt", "ventas.202607.txt", "ventas.202609.txt", "ventas.202610.txt"];
  const disponibles = conjuntos.map((conjunto) => conjunto.archivoVentas);
  const candidatos = preferidos.filter((archivo) => disponibles.includes(archivo));
  const base = parametrosColapsoDelVideo();
  for (const archivo of candidatos) {
    alAvanzar(`Probando ${archivo}…`);
    const resultado = await experimentacionService.ejecutarColapso({ ...base, archivoVentas: archivo });
    const ejecucion = resultado.ejecuciones[0];
    const ocurrio = ejecucion?.colapsoOcurrido ?? resultado.escenario.colapsoOcurrido;
    const minuto = ejecucion?.minutoColapso ?? resultado.escenario.minutoColapso;
    if (ocurrio && minuto !== null && minuto !== undefined && minuto >= 2 * MINUTOS_POR_DIA + 7 * 60) {
      return {
        archivoVentas: archivo,
        minutoColapso: minuto,
        fechaHoraColapso: ejecucion?.fechaHoraColapso ?? resultado.escenario.fechaHoraColapso ?? "",
      };
    }
  }
  return null;
}

/** Espera a que la consola termine de planificar y abra el Centro de Control. */
async function esperarPlan(piloto: Piloto) {
  await piloto.esperarA(
    () => {
      const actual = estado();
      if (actual.error) {
        throw new Error(actual.error);
      }
      return !actual.cargando && actual.escenario !== null && window.location.pathname === "/";
    },
    20 * 60_000,
    "el plan de la simulación",
  );
  await piloto.esperar(1500);
}

/** Fija la configuración de la consola que se mostrará al grabar (sin averías ni pedidos de una corrida anterior). */
function prepararConsola(modo: "5D" | "COLAPSO") {
  const actual = estado();
  actual.reiniciarDatos();
  if (modo === "5D") {
    actual.actualizarParametros5D(INICIO_VIDEO);
  } else {
    actual.actualizarParametrosColapso(INICIO_VIDEO);
  }
  actual.setModoSimulacion("1D");
}

// ------------------------------------------------------------------ video 1

/** Video 1 · Simulación semanal (5 días): configuración, reproducción con los colores del semáforo y reporte. */
export async function grabarSemanal(piloto: Piloto, conjuntos: ConjuntoDatos[], mesElegido: string | null) {
  await restaurarOperacionReal();
  const mes = mesElegido ?? elegirMes(conjuntos, MESES_SEMANAL);
  prepararConsola("5D");
  piloto.navegarSinCursor("/");
  piloto.cursor.mostrar();
  await piloto.esperar(2500);

  // Bloque inicial: configuración y arranque.
  await piloto.ir("/simulacion", "Consola de Simulación");
  await piloto.clic(() => boton("Simulación 5 días"), "la pestaña 5 días");
  await piloto.esperar(700);
  await piloto.elegir(() => campo("Mes de operación"), mes, "el mes de operación");
  await piloto.escribir(() => campo("Día de inicio (1 a 27)"), "1", "el día de inicio");
  await piloto.elegir(() => campo("Hora de inicio del primer turno"), "7", "la hora de inicio");
  await piloto.elegir(() => campo("Algoritmo"), "IACO", "el algoritmo");
  await piloto.sobrevolar(() => elemento(".consola__info-5d"), 2500, "el resumen de los 5 días");
  await piloto.clic(() => boton("Ejecutar simulación 5 días"), "Ejecutar");
  await esperarPlan(piloto);

  // Bloque intermedio: reproducción a 120x (5 días en un minuto) con leyenda, almacenes y flota.
  await piloto.elegir(velocidad, "120", "la velocidad");
  await piloto.clic(reproducir, "Reproducir");
  await piloto.esperar(3000);
  await piloto.clic(() => boton("Leyenda"), "la leyenda");
  await piloto.esperar(7000);
  await piloto.clic(() => boton("Leyenda"), "la leyenda");
  await piloto.clic(() => elemento('button[aria-label^="Almacenes"]'), "los almacenes");
  await piloto.esperar(8000);
  await piloto.clic(() => conTexto('[role="tab"]', "Flota"), "la pestaña Flota");
  await piloto.esperar(9000);
  await piloto.clic(() => conTexto('[role="tab"]', "Pedidos"), "la pestaña Pedidos");
  await piloto.esperar(6000);
  await piloto.clic(() => elemento('button[aria-label="Contraer paneles"]'), "contraer paneles");
  await piloto.esperarA(() => !estado().reproduciendo, 5 * 60_000, "el fin de los 5 días");

  // Bloque final: reporte del periodo.
  await piloto.esperarA(() => elemento(".reporte-final"), 10_000, "el reporte final");
  await piloto.esperar(2000);
  await piloto.sobrevolar(() => elemento(".reporte-final__kpis"), 5000, "los indicadores");
  await piloto.recorrer(() => elemento(".reporte-final__cuerpo"), 1100, 16_000, "el reporte");
  await piloto.esperar(4000);
}

// ------------------------------------------------------------------ video 2

/** Video 2 · Operaciones día a día, con el reloj acelerado: rondas, desvío por prioridad y cambio de flota. */
export async function grabarDiaADia(piloto: Piloto, aceleracion: number) {
  await guardarParametrosOriginales();
  await operacionService.iniciarDemostracion(aceleracion);
  piloto.navegarSinCursor("/tiempo-real");
  piloto.cursor.mostrar();
  await piloto.esperar(3500);

  // Bloque inicial: tabla limpia, bloqueo y ronda 1 (a mano y por archivo).
  await piloto.ir("/registro", "Registro de pedidos");
  await piloto.clic(() => boton("Limpiar operación"), "Limpiar operación", { confirmar: true });
  await piloto.esperar(1200);
  await piloto.escribir(() => elemento(".registro__bloqueo-linea input"), BLOQUEO_PRUEBA, "el bloqueo", { msPorTecla: 28 });
  await piloto.clic(() => boton("Agregar bloqueo"), "Agregar bloqueo");
  await piloto.esperar(1500);
  for (const linea of RONDA_1.slice(0, 2)) {
    await piloto.escribir(() => elemento('input[aria-label="Ingreso rápido de un pedido"]'), linea, "el ingreso rápido", {
      enviar: true,
    });
    await piloto.esperar(1200);
  }
  await piloto.adjuntar(() => elemento('.registro__archivo input[type="file"]'), "ronda1.txt", RONDA_1.slice(2).join("\n"));
  await piloto.clic(() => boton("Registrar pedidos del archivo"), "Registrar pedidos del archivo");
  await piloto.esperar(3000);
  await piloto.ir("/tiempo-real", "Operación en tiempo real");
  await piloto.esperar(3000);
  await abrirPanel(piloto, "Pedidos");
  await piloto.esperar(12_000);

  // Bloque intermedio: ronda 2 (4 h) cuando las unidades ya están en ruta; cambian de destino.
  await piloto.ir("/registro", "Registro de pedidos");
  await piloto.adjuntar(() => elemento('.registro__archivo input[type="file"]'), "ronda2.txt", RONDA_2.join("\n"));
  await piloto.clic(() => boton("Registrar pedidos del archivo"), "Registrar pedidos del archivo");
  await piloto.esperar(2000);
  await piloto.ir("/tiempo-real", "Operación en tiempo real");
  await abrirPanel(piloto, "Alertas");
  await piloto.esperarA(() => estado().cambiosDestinoDiaADia.length > 0, 90_000, "los cambios de destino");
  await piloto.esperar(1500);
  await piloto.sobrevolar(
    () => conTexto(".panel-alertas__alerta", "cambió de destino") ?? elemento(".panel-alertas"),
    7000,
    "las alertas de cambio de destino",
  );
  // Las unidades desviadas giran hacia los pedidos de 4 h en el mapa.
  await piloto.esperar(14_000);

  // Bloque final: cambio de flota en vivo, entregas y reporte.
  await piloto.ir("/configuracion", "Configuración");
  const autos = await piloto.encontrar(() => campo("Autos"), "el campo Autos");
  const actuales = Number((autos as HTMLInputElement).value) || 10;
  await piloto.escribir(() => campo("Autos"), String(actuales + 5), "el campo Autos");
  await piloto.clic(() => boton("Guardar cambios"), "Guardar cambios");
  await piloto.esperar(2500);
  await piloto.ir("/tiempo-real", "Operación en tiempo real");
  await abrirPanel(piloto, "Flota");
  await piloto.esperar(15_000);
  await piloto.ir("/registro", "Registro de pedidos");
  await piloto.sobrevolar(() => conTexto("h2", "Cambios de destino por prioridad"), 4000, "los cambios de destino");
  await piloto.sobrevolar(() => conTexto("th", "Entrega"), 5000, "la columna Entrega");
  await piloto.ir("/tiempo-real", "Operación en tiempo real");
  await piloto.clic(() => elemento('button[title="Reporte de la operación en curso"]'), "Reporte");
  await piloto.esperar(3000);
  await piloto.recorrer(() => elemento(".reporte-final__cuerpo"), 800, 9000, "el reporte");
  await piloto.esperar(2000);
  await piloto.clic(() => elemento('button[aria-label="Cerrar reporte"]'), "cerrar el reporte");
  await piloto.esperar(8000);
}

// ------------------------------------------------------------------ video 3

/** Video 3 · Simulación al colapso: arranque, día previo, momento del colapso y reporte (≈ 30 s cada parte). */
export async function grabarColapso(piloto: Piloto, mes: MesColapso) {
  await restaurarOperacionReal();
  prepararConsola("COLAPSO");
  piloto.navegarSinCursor("/");
  piloto.cursor.mostrar();
  await piloto.esperar(2500);

  // Parte 1: configuración y arranque.
  await piloto.ir("/simulacion", "Consola de Simulación");
  await piloto.clic(() => boton("Simulación hasta el colapso"), "la pestaña hasta el colapso");
  await piloto.esperar(700);
  await piloto.elegir(() => campo("Mes de operación"), mes.archivoVentas, "el mes de operación");
  await piloto.escribir(() => campo("Día de inicio (1 a 31)"), "1", "el día de inicio");
  await piloto.elegir(() => campo("Hora de inicio del primer turno"), "7", "la hora de inicio");
  await piloto.elegir(() => campo("Algoritmo"), "IACO", "el algoritmo");
  await piloto.sobrevolar(() => elemento(".consola__info-colapso"), 3000, "el criterio de colapso");
  await piloto.clic(() => boton("Ejecutar simulación hasta el colapso"), "Ejecutar");
  await esperarPlan(piloto);
  const escenario = estado().escenario;
  const minutoColapso = estado().ejecuciones[0]?.minutoColapso ?? escenario?.minutoColapso ?? mes.minutoColapso;
  await piloto.elegir(velocidad, "60", "la velocidad");
  await piloto.clic(reproducir, "Reproducir");
  await piloto.esperar(6000);

  // Parte 2: desde un día antes del colapso.
  await piloto.clic(pausar, "Pausar");
  const inicio = escenario?.minutoInicio ?? 0;
  const fin = Math.max(minutoColapso, inicio + 1);
  await piloto.apuntar(() => elemento(".linea-tiempo input[type='range']"), (minutoColapso - MINUTOS_POR_DIA - inicio) / (fin - inicio), 0.5, "la línea de tiempo");
  estado().setMinutoActual(minutoColapso - MINUTOS_POR_DIA);
  await piloto.esperar(1200);
  await piloto.clic(reproducir, "Reproducir");
  await piloto.sobrevolar(pausar, 0, "Pausar");
  await piloto.esperarA(() => estado().minutoActual >= minutoColapso - 150, 90_000, "las horas previas al colapso");

  // Parte 3: la hora y cuarenta previas, despacio (4 min/s ≈ 25 s), hasta el mensaje de colapso.
  await piloto.clic(pausar, "Pausar");
  estado().setMinutoActual(minutoColapso - 100);
  await piloto.elegir(velocidad, "4", "la velocidad");
  await piloto.clic(reproducir, "Reproducir");
  await piloto.esperarA(() => !estado().reproduciendo && estado().minutoActual >= minutoColapso, 90_000, "el colapso");
  await piloto.esperarA(() => elemento(".reporte-final"), 10_000, "el reporte del colapso");
  await piloto.esperar(2500);
  await piloto.clic(() => elemento('button[aria-label="Cerrar reporte"]'), "cerrar el reporte");
  await piloto.sobrevolar(() => elemento(".centro-control__alerta-colapso"), 6000, "el mensaje de colapso");

  // Parte 4: reporte de salida.
  await piloto.clic(() => elemento('button[title="Reporte de la planificación en curso"]'), "Reporte");
  await piloto.esperar(1500);
  await piloto.sobrevolar(() => elemento(".reporte-final__colapso"), 4000, "la fecha y el motivo del colapso");
  await piloto.recorrer(() => elemento(".reporte-final__cuerpo"), 1100, 12_000, "el reporte");
  await piloto.esperar(4000);
}
