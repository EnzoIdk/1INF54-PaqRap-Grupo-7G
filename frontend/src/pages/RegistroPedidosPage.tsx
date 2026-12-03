import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import axios from "axios";
import { AlertTriangle, CheckCircle2, Construction, Eraser, FileUp, PackagePlus, Route, Zap } from "lucide-react";
import Encabezado from "../components/layout/Encabezado";
import RelojSimulacion from "../components/comunes/RelojSimulacion";
import Boton from "../components/comunes/Boton";
import Badge from "../components/comunes/Badge";
import Tabla, { type ColumnaTabla } from "../components/comunes/Tabla";
import { useAuth } from "../auth/AuthContext";
import { operacionService } from "../services/operacionService";
import type { CambioDestinoDto, OperacionResponse, PedidoOperacionDto } from "../types/Operacion";
import { COLOR_ESTADO_PEDIDO, FONDO_ESTADO_PEDIDO } from "../utils/constants";
import { ahoraEnLima, ZONA_HORARIA_OPERACION } from "../utils/tiempoReal";
import "./RegistroPedidosPage.css";

const PLAZOS = [
  { valor: 36, etiqueta: "36 h · regular" },
  { valor: 18, etiqueta: "18 h · priorizado" },
  { valor: 12, etiqueta: "12 h · priorizado" },
  { valor: 8, etiqueta: "8 h · priorizado" },
  { valor: 4, etiqueta: "4 h · priorizado" },
];
const PLAZOS_VALIDOS = PLAZOS.map((plazo) => plazo.valor);
const SEGUNDOS_ENTRE_CONSULTAS = 3;
/** Ingreso rápido: x,y,cliente,cantidad,plazo (con o sin la marca ##d##h##m: del archivo de ventas). */
const PATRON_RAPIDO = /^(?:\d{1,2}d\d{1,2}h\d{1,2}m\s*:)?\s*(\d{1,2})\s*,\s*(\d{1,2})\s*,\s*(c?-?\d{1,8})\s*,\s*(\d{1,3})\s*,\s*(\d{1,2})\s*$/i;

const ESTADO_VISUAL = {
  PENDIENTE: { texto: "Sin unidad", clave: "PENDIENTE" },
  PROGRAMADO: { texto: "Programado", clave: "ASIGNADO" },
  EN_RUTA: { texto: "En ruta", clave: "EN_RUTA" },
  ENTREGADO: { texto: "Entregado", clave: "ENTREGADO" },
} as const;

const HORA_LIMA = new Intl.DateTimeFormat("es-PE", {
  timeZone: ZONA_HORARIA_OPERACION,
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});
const FECHA_HORA_LIMA = new Intl.DateTimeFormat("es-PE", {
  timeZone: ZONA_HORARIA_OPERACION,
  day: "2-digit",
  month: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});

interface Formulario {
  posX: string;
  posY: string;
  clienteId: string;
  cantidadProducto: string;
  plazoHoras: string;
}

const FORMULARIO_VACIO: Formulario = { posX: "", posY: "", clienteId: "", cantidadProducto: "", plazoHoras: "36" };

function mensajeError(causa: unknown, predeterminado: string): string {
  if (axios.isAxiosError(causa)) {
    const datos = causa.response?.data as { mensaje?: string; message?: string; errores?: Record<string, string> } | undefined;
    if (datos?.errores) {
      return Object.entries(datos.errores)
        .map(([campo, motivo]) => `${campo}: ${motivo}`)
        .join(" · ");
    }
    return datos?.mensaje ?? datos?.message ?? predeterminado;
  }
  return predeterminado;
}

function validar(formulario: Formulario): string | null {
  const x = Number(formulario.posX);
  const y = Number(formulario.posY);
  const cantidad = Number(formulario.cantidadProducto);
  if (formulario.posX === "" || !Number.isInteger(x) || x < 0 || x > 70) return "X debe estar entre 0 y 70.";
  if (formulario.posY === "" || !Number.isInteger(y) || y < 0 || y > 50) return "Y debe estar entre 0 y 50.";
  if (!/^c?\d{1,8}$/i.test(formulario.clienteId.trim())) return "El cliente debe tener la forma c1234.";
  if (!Number.isInteger(cantidad) || cantidad < 1 || cantidad > 999) return "La cantidad debe estar entre 1 y 999.";
  if (!PLAZOS_VALIDOS.includes(Number(formulario.plazoHoras))) return "El plazo debe ser 36, 18, 12, 8 o 4 h.";
  return null;
}

/**
 * Registro de pedidos de la operación día a día (RF-01, RF-44), separado
 * del mapa: aquí trabajan los empleados que reciben los pedidos. Cada
 * pedido entra a la operación compartida con la hora del servidor y se
 * planifica de inmediato; la lista muestra los de todos los empleados.
 */
const RegistroPedidosPage = () => {
  const { usuario } = useAuth();
  const esAdmin = usuario?.rol === "ADMIN";
  const [formulario, setFormulario] = useState<Formulario>(FORMULARIO_VACIO);
  const [rapido, setRapido] = useState("");
  const [enviando, setEnviando] = useState(false);
  const [confirmacion, setConfirmacion] = useState<PedidoOperacionDto | null>(null);
  const [error, setError] = useState("");
  const [estado, setEstado] = useState<OperacionResponse | null>(null);
  const [archivo, setArchivo] = useState<File | null>(null);
  const [resultadoArchivo, setResultadoArchivo] = useState<{ texto: string; rechazos: string[] } | null>(null);
  const [errorArchivo, setErrorArchivo] = useState("");
  const [lineaBloqueo, setLineaBloqueo] = useState("");
  const [mesBloqueo, setMesBloqueo] = useState(() => {
    const ahora = ahoraEnLima();
    return `${ahora.anio}-${String(ahora.mes).padStart(2, "0")}`;
  });
  const [resultadoBloqueo, setResultadoBloqueo] = useState("");
  const [errorBloqueo, setErrorBloqueo] = useState("");
  const entradaXRef = useRef<HTMLInputElement>(null);
  const entradaArchivoRef = useRef<HTMLInputElement>(null);

  const actualizar = useCallback(async () => {
    try {
      setEstado(await operacionService.pedidos());
    } catch {
      // Se reintenta en la siguiente consulta.
    }
  }, []);

  useEffect(() => {
    void actualizar();
    const intervalo = window.setInterval(() => void actualizar(), SEGUNDOS_ENTRE_CONSULTAS * 1000);
    return () => window.clearInterval(intervalo);
  }, [actualizar]);

  const enviar = async (datos: Formulario) => {
    const problema = validar(datos);
    if (problema) {
      setError(problema);
      return false;
    }
    setEnviando(true);
    setError("");
    try {
      const registrado = await operacionService.registrar({
        clienteId: datos.clienteId.trim(),
        posX: Number(datos.posX),
        posY: Number(datos.posY),
        cantidadProducto: Number(datos.cantidadProducto),
        plazoHoras: Number(datos.plazoHoras),
      });
      setConfirmacion(registrado);
      void actualizar();
      return true;
    } catch (causa) {
      setError(mensajeError(causa, "No se pudo registrar el pedido."));
      return false;
    } finally {
      setEnviando(false);
    }
  };

  const registrarFormulario = async (evento: FormEvent<HTMLFormElement>) => {
    evento.preventDefault();
    if (await enviar(formulario)) {
      setFormulario({ ...FORMULARIO_VACIO, plazoHoras: formulario.plazoHoras });
      entradaXRef.current?.focus();
    }
  };

  const registrarRapido = async (evento: FormEvent<HTMLFormElement>) => {
    evento.preventDefault();
    const coincidencia = PATRON_RAPIDO.exec(rapido.trim());
    if (!coincidencia) {
      setError("Ingreso rápido: escriba x,y,cliente,cantidad,plazo — por ejemplo 69,49,c9999,90,36");
      return;
    }
    const [, x, y, cliente, cantidad, plazo] = coincidencia;
    if (await enviar({ posX: x, posY: y, clienteId: cliente, cantidadProducto: cantidad, plazoHoras: plazo })) {
      setRapido("");
    }
  };

  const subirArchivo = async (evento: FormEvent<HTMLFormElement>) => {
    evento.preventDefault();
    if (!archivo) return;
    setErrorArchivo("");
    setResultadoArchivo(null);
    try {
      const resultado = await operacionService.registrarArchivo(archivo);
      setResultadoArchivo({
        texto:
          `${resultado.pedidosRegistrados} de ${resultado.lineasLeidas} pedidos registrados` +
          (resultado.codigos.length > 0 ? ` (${resultado.codigos[0]} a ${resultado.codigos[resultado.codigos.length - 1]})` : "") +
          ".",
        rechazos: resultado.rechazos,
      });
      setArchivo(null);
      if (entradaArchivoRef.current) entradaArchivoRef.current.value = "";
      void actualizar();
    } catch (causa) {
      setErrorArchivo(mensajeError(causa, "No se pudo cargar el archivo."));
    }
  };

  const registrarBloqueo = async (evento: FormEvent<HTMLFormElement>) => {
    evento.preventDefault();
    setErrorBloqueo("");
    setResultadoBloqueo("");
    const [anio, mes] = mesBloqueo.split("-").map(Number);
    try {
      const resultado = await operacionService.registrarBloqueo(lineaBloqueo.trim(), anio, mes);
      setResultadoBloqueo(
        `Bloqueo agregado a ${resultado.nombre} (${resultado.registrosAceptados} bloqueo(s) en el archivo). La operación se replanifica.`,
      );
      setLineaBloqueo("");
    } catch (causa) {
      setErrorBloqueo(mensajeError(causa, "No se pudo registrar el bloqueo."));
    }
  };

  const reiniciar = async () => {
    if (
      !window.confirm(
        "¿Limpiar la operación día a día? Se borran todos los pedidos registrados en línea y el plan vigente. No se puede deshacer.",
      )
    ) {
      return;
    }
    try {
      setEstado(await operacionService.reiniciar());
      setConfirmacion(null);
    } catch (causa) {
      setError(mensajeError(causa, "No se pudo limpiar la operación."));
    }
  };

  const inicioMes = estado?.inicioMesEpochMs ?? 0;
  const aHora = (minuto: number) => FECHA_HORA_LIMA.format(new Date(inicioMes + minuto * 60_000));

  const columnas: ColumnaTabla<PedidoOperacionDto>[] = useMemo(
    () => [
      { encabezado: "Pedido", renderizar: (pedido) => pedido.codigo, cifra: true },
      { encabezado: "Hora", renderizar: (pedido) => HORA_LIMA.format(new Date(pedido.registradoEpochMs)), cifra: true },
      { encabezado: "Cliente", renderizar: (pedido) => pedido.clienteId },
      { encabezado: "Destino", renderizar: (pedido) => `(${pedido.posX}, ${pedido.posY})`, cifra: true },
      {
        encabezado: "Cant.",
        renderizar: (pedido) =>
          pedido.partes > 1 ? (
            <span title={`Se entrega en ${pedido.partes} partes`}>
              {pedido.cantidadProducto} <span className="texto-tenue">({pedido.partes})</span>
            </span>
          ) : (
            pedido.cantidadProducto
          ),
        cifra: true,
      },
      { encabezado: "Plazo", renderizar: (pedido) => `${pedido.plazoHoras} h`, cifra: true },
      {
        encabezado: "Estado",
        renderizar: (pedido) => {
          const visual = ESTADO_VISUAL[pedido.estado];
          return (
            <Badge
              texto={pedido.estado === "EN_RUTA" && pedido.partes > 1 ? `En ruta · ${pedido.partesEntregadas}/${pedido.partes}` : visual.texto}
              color={COLOR_ESTADO_PEDIDO[visual.clave]}
              colorFondo={FONDO_ESTADO_PEDIDO[visual.clave]}
            />
          );
        },
      },
      {
        encabezado: "Entrega",
        renderizar: (pedido) => {
          if (pedido.minutoEntregaEstimada === null) return "—";
          const entrega = aHora(pedido.minutoEntregaEstimada);
          // Fuera de plazo se marca en la misma celda para no ensanchar la tabla con otra columna.
          return pedido.atrasado && pedido.estado !== "ENTREGADO" ? (
            <span className="registro__tarde" title={`Fuera de plazo: el límite era ${aHora(pedido.minutoLimite)}`}>
              <AlertTriangle size={12} aria-label="Fuera de plazo" />
              {entrega}
            </span>
          ) : (
            entrega
          );
        },
        cifra: true,
      },
      {
        encabezado: "Unidad",
        renderizar: (pedido) =>
          pedido.unidades.length === 0 ? (
            "—"
          ) : (
            <span title={pedido.unidades.join(", ")}>
              {pedido.unidades[0]}
              {pedido.unidades.length > 1 && <span className="texto-tenue"> +{pedido.unidades.length - 1}</span>}
            </span>
          ),
      },
      {
        encabezado: "Por",
        renderizar: (pedido) => (
          <span className="registro__por" title={pedido.registradoPor ?? undefined}>
            {pedido.registradoPor ?? "—"}
          </span>
        ),
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [inicioMes],
  );

  const pedidos = estado?.pedidos ?? [];
  const resumen = {
    total: pedidos.length,
    sinUnidad: pedidos.filter((pedido) => pedido.estado === "PENDIENTE").length,
    enRuta: pedidos.filter((pedido) => pedido.estado === "EN_RUTA").length,
    entregados: pedidos.filter((pedido) => pedido.estado === "ENTREGADO").length,
  };
  const cambios: CambioDestinoDto[] = (estado?.cambiosDestino ?? []).slice(0, 6);

  return (
    <div className="registro">
      <Encabezado
        titulo="Registro de pedidos"
        contexto="Operación día a día · cada pedido entra con la hora del servidor y se planifica de inmediato"
        extremo={<RelojSimulacion minutoSimulacionActual={0} segundosRealesTranscurridos={0} soloHoraReal />}
      />

      <div className="registro__cuerpo">
        <div className="registro__columna-formularios">
          <section className="tarjeta">
            <header className="tarjeta__encabezado">
              <div>
                <h2 className="tarjeta__titulo">Nuevo pedido</h2>
                <p className="tarjeta__contexto">Ubicación en km de la ciudad (0–70, 0–50). Pedidos grandes se entregan en partes.</p>
              </div>
            </header>
            <div className="tarjeta__cuerpo">
              <form className="registro__formulario" onSubmit={registrarFormulario}>
                <label>
                  <span>X</span>
                  <input
                    ref={entradaXRef}
                    type="number"
                    min={0}
                    max={70}
                    value={formulario.posX}
                    onChange={(evento) => setFormulario({ ...formulario, posX: evento.target.value })}
                    autoFocus
                  />
                </label>
                <label>
                  <span>Y</span>
                  <input
                    type="number"
                    min={0}
                    max={50}
                    value={formulario.posY}
                    onChange={(evento) => setFormulario({ ...formulario, posY: evento.target.value })}
                  />
                </label>
                <label>
                  <span>Cliente</span>
                  <input
                    type="text"
                    placeholder="c9999"
                    value={formulario.clienteId}
                    onChange={(evento) => setFormulario({ ...formulario, clienteId: evento.target.value })}
                  />
                </label>
                <label>
                  <span>Cantidad</span>
                  <input
                    type="number"
                    min={1}
                    max={999}
                    value={formulario.cantidadProducto}
                    onChange={(evento) => setFormulario({ ...formulario, cantidadProducto: evento.target.value })}
                  />
                </label>
                <label className="registro__plazo">
                  <span>Plazo</span>
                  <select
                    value={formulario.plazoHoras}
                    onChange={(evento) => setFormulario({ ...formulario, plazoHoras: evento.target.value })}
                  >
                    {PLAZOS.map((plazo) => (
                      <option key={plazo.valor} value={plazo.valor}>
                        {plazo.etiqueta}
                      </option>
                    ))}
                  </select>
                </label>
                <Boton variante="accion" type="submit" icono={<PackagePlus size={15} />} disabled={enviando}>
                  {enviando ? "Registrando…" : "Registrar pedido"}
                </Boton>
              </form>

              <form className="registro__rapido" onSubmit={registrarRapido}>
                <Zap size={14} aria-hidden />
                <input
                  type="text"
                  value={rapido}
                  placeholder="Ingreso rápido: x,y,cliente,cantidad,plazo — p. ej. 69,49,c9999,90,36 y Enter"
                  aria-label="Ingreso rápido de un pedido"
                  onChange={(evento) => setRapido(evento.target.value)}
                />
              </form>

              {error && (
                <p className="registro__aviso" role="alert">
                  {error}
                </p>
              )}
              {confirmacion && !error && (
                <p className="registro__confirmacion" role="status">
                  <CheckCircle2 size={15} aria-hidden />
                  <span>
                    <strong>{confirmacion.codigo}</strong> registrado a las{" "}
                    {HORA_LIMA.format(new Date(confirmacion.registradoEpochMs))} · {confirmacion.clienteId} ·{" "}
                    ({confirmacion.posX}, {confirmacion.posY}) · {confirmacion.cantidadProducto} u · {confirmacion.plazoHoras} h
                  </span>
                </p>
              )}
            </div>
          </section>

          <section className="tarjeta">
            <header className="tarjeta__encabezado">
              <div>
                <h2 className="tarjeta__titulo">Cargar pedidos desde un archivo</h2>
                <p className="tarjeta__contexto">
                  Una línea por pedido con el formato de ventas: <code>x,y,cIdCliente,cantidad,plazo</code> (la marca{" "}
                  <code>##d##h##m:</code> es opcional). Todos entran con la hora actual.
                </p>
              </div>
            </header>
            <div className="tarjeta__cuerpo">
              <form className="registro__archivo" onSubmit={subirArchivo}>
                <input
                  ref={entradaArchivoRef}
                  type="file"
                  accept=".txt,.csv,text/plain"
                  onChange={(evento) => setArchivo(evento.target.files?.[0] ?? null)}
                />
                <Boton variante="secundario" type="submit" icono={<FileUp size={15} />} disabled={!archivo}>
                  Registrar pedidos del archivo
                </Boton>
              </form>
              {errorArchivo && <p className="registro__aviso">{errorArchivo}</p>}
              {resultadoArchivo && (
                <div className="registro__confirmacion registro__confirmacion--bloque">
                  <CheckCircle2 size={15} aria-hidden />
                  <div>
                    {resultadoArchivo.texto}
                    {resultadoArchivo.rechazos.length > 0 && (
                      <ul>
                        {resultadoArchivo.rechazos.slice(0, 5).map((rechazo) => (
                          <li key={rechazo}>{rechazo}</li>
                        ))}
                      </ul>
                    )}
                  </div>
                </div>
              )}
            </div>
          </section>

          <section className="tarjeta">
            <header className="tarjeta__encabezado">
              <div>
                <h2 className="tarjeta__titulo">Registrar bloqueo</h2>
                <p className="tarjeta__contexto">
                  Formato del archivo del cliente: <code>01d01h10m-31d23h40m:23,17,28,17</code>. Se agrega al archivo de
                  bloqueos del mes y la operación se replanifica.
                </p>
              </div>
            </header>
            <div className="tarjeta__cuerpo">
              <form className="registro__bloqueo" onSubmit={registrarBloqueo}>
                <label>
                  <span>Mes</span>
                  <input type="month" value={mesBloqueo} onChange={(evento) => setMesBloqueo(evento.target.value)} />
                </label>
                <label className="registro__bloqueo-linea">
                  <span>Bloqueo</span>
                  <input
                    type="text"
                    value={lineaBloqueo}
                    placeholder="##d##h##m-##d##h##m:x1,y1,x2,y2,…"
                    onChange={(evento) => setLineaBloqueo(evento.target.value)}
                  />
                </label>
                <Boton variante="secundario" type="submit" icono={<Construction size={15} />} disabled={!lineaBloqueo.trim()}>
                  Agregar bloqueo
                </Boton>
              </form>
              {errorBloqueo && <p className="registro__aviso">{errorBloqueo}</p>}
              {resultadoBloqueo && <p className="registro__confirmacion">{resultadoBloqueo}</p>}
            </div>
          </section>

          {esAdmin && (
            <section className="tarjeta">
              <header className="tarjeta__encabezado">
                <div>
                  <h2 className="tarjeta__titulo">Operación</h2>
                  <p className="tarjeta__contexto">
                    Antes de empezar a operar, la tabla de pedidos debe estar limpia (sin datos históricos ni proyectados).
                  </p>
                </div>
              </header>
              <div className="tarjeta__cuerpo">
                <Boton variante="destructivo" icono={<Eraser size={15} />} onClick={() => void reiniciar()}>
                  Limpiar operación
                </Boton>
              </div>
            </section>
          )}
        </div>

        <div className="registro__columna-lista">
          <section className="tarjeta registro__lista">
            <header className="tarjeta__encabezado">
              <div>
                <h2 className="tarjeta__titulo">Pedidos registrados</h2>
                <p className="tarjeta__contexto">
                  {resumen.total} pedido(s) · {resumen.enRuta} en ruta · {resumen.entregados} entregado(s)
                  {resumen.sinUnidad > 0 ? ` · ${resumen.sinUnidad} sin unidad` : ""}
                  {estado?.replanificando ? " · replanificando…" : ""}. Se actualiza cada {SEGUNDOS_ENTRE_CONSULTAS} s con los
                  pedidos de todos los empleados.
                </p>
              </div>
            </header>
            <div className="tarjeta__cuerpo">
              <Tabla
                columnas={columnas}
                filas={pedidos}
                obtenerLlave={(pedido) => pedido.id}
                mensajeVacio="Aún no hay pedidos registrados en la operación."
                nombrePlural="pedidos"
              />
            </div>
          </section>

          {cambios.length > 0 && (
            <section className="tarjeta">
              <header className="tarjeta__encabezado">
                <div>
                  <h2 className="tarjeta__titulo">Cambios de destino por prioridad</h2>
                  <p className="tarjeta__contexto">Unidades en ruta que pasaron a atender pedidos más urgentes con su carga.</p>
                </div>
              </header>
              <ul className="tarjeta__cuerpo registro__cambios">
                {cambios.map((cambio) => (
                  <li key={`${cambio.codigoUnidad}-${cambio.minuto}`}>
                    <Route size={14} aria-hidden />
                    <span>
                      <strong>{cambio.codigoUnidad}</strong> a las {aHora(cambio.minuto)} en ({cambio.posX}, {cambio.posY}) →{" "}
                      {cambio.pedidosNuevos.join(", ")}
                      {cambio.pedidosRetirados.length > 0 && (
                        <span className="texto-tenue"> · deja {cambio.pedidosRetirados.join(", ")}</span>
                      )}
                    </span>
                  </li>
                ))}
              </ul>
            </section>
          )}
        </div>
      </div>
    </div>
  );
};

export default RegistroPedidosPage;
