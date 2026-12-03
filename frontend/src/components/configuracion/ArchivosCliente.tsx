import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import axios from "axios";
import { FileUp, RefreshCw, Trash2 } from "lucide-react";
import Boton from "../comunes/Boton";
import {
  experimentacionService,
  type ArchivoDatos,
  type ResultadoSubida,
  type TipoArchivoDatos,
} from "../../services/experimentacionService";
import { useSimulacionStore } from "../../store/simulacionStore";
import "./ArchivosCliente.css";

interface ArchivosClienteProps {
  esAdmin: boolean;
}

const TIPOS: { valor: TipoArchivoDatos; etiqueta: string; convencion: string; formato: string }[] = [
  {
    valor: "VENTAS",
    etiqueta: "Ventas (pedidos)",
    convencion: "ventas.aaaamm.txt",
    formato: "##d##h##m:posX,posY,cIdCliente,cantidad,plazoHoras",
  },
  {
    valor: "BLOQUEOS",
    etiqueta: "Bloqueos de calles",
    convencion: "bloqueo.aamm.txt",
    formato: "##d##h##m-##d##h##m:x1,y1,x2,y2,…",
  },
  {
    valor: "MANTENIMIENTO",
    etiqueta: "Mantenimiento preventivo",
    convencion: "mant.preventivo.mm.mm.txt",
    formato: "aaaammdd:TTNN",
  },
];

function tipoDe(nombre: string): TipoArchivoDatos | null {
  if (/^ventas\.\d{6}\.txt$/.test(nombre)) return "VENTAS";
  if (/^bloqueo\.\d{4}\.txt$/.test(nombre)) return "BLOQUEOS";
  if (/^mant\.preventivo\.\d{2}\.\d{2}\.txt$/.test(nombre)) return "MANTENIMIENTO";
  return null;
}

function mensajeError(causa: unknown, predeterminado: string): string {
  if (axios.isAxiosError(causa)) {
    const datos = causa.response?.data as { mensaje?: string; message?: string } | undefined;
    return datos?.mensaje ?? datos?.message ?? predeterminado;
  }
  return predeterminado;
}

const kb = (bytes: number) => (bytes >= 1024 * 1024 ? `${(bytes / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`);

/**
 * Archivos del cliente: lista los de ventas, bloqueos y mantenimiento que el
 * planificador puede usar y, a un administrador, le permite subir nuevos
 * (o reemplazar uno existente). El backend lee el archivo antes de guardarlo
 * y responde cuántas líneas aceptó y por qué rechazó las demás.
 */
const ArchivosCliente = ({ esAdmin }: ArchivosClienteProps) => {
  const setConjuntos = useSimulacionStore((estado) => estado.setConjuntos);
  const [archivos, setArchivos] = useState<ArchivoDatos[]>([]);
  const [tipo, setTipo] = useState<TipoArchivoDatos | "AUTO">("AUTO");
  const [elegidos, setElegidos] = useState<File[]>([]);
  const [enviando, setEnviando] = useState<string | null>(null);
  const [resultados, setResultados] = useState<ResultadoSubida[]>([]);
  const [rechazados, setRechazados] = useState<{ nombre: string; motivo: string }[]>([]);
  const [error, setError] = useState("");
  const [filtro, setFiltro] = useState<TipoArchivoDatos | "TODOS">("TODOS");
  const entradaRef = useRef<HTMLInputElement>(null);

  const actualizar = useCallback(async () => {
    try {
      setArchivos(await experimentacionService.listarArchivos());
      // La Consola de Simulación ofrece los meses nuevos sin recargar la página.
      setConjuntos(await experimentacionService.listarConjuntos());
    } catch (causa) {
      setError(mensajeError(causa, "No se pudo cargar la lista de archivos."));
    }
  }, [setConjuntos]);

  useEffect(() => {
    void actualizar();
  }, [actualizar]);

  const elegido = tipo === "AUTO" ? null : TIPOS.find((opcion) => opcion.valor === tipo)!;

  // Se suben de a uno: cada archivo se valida por separado y un rechazo no detiene a los demás.
  const subir = async (evento: FormEvent<HTMLFormElement>) => {
    evento.preventDefault();
    if (elegidos.length === 0) {
      return;
    }
    setError("");
    setResultados([]);
    setRechazados([]);
    const aceptados: ResultadoSubida[] = [];
    const fallidos: { nombre: string; motivo: string }[] = [];
    for (const archivo of elegidos) {
      setEnviando(archivo.name);
      try {
        aceptados.push(await experimentacionService.subirArchivo(archivo, tipo === "AUTO" ? undefined : tipo));
      } catch (causa) {
        fallidos.push({ nombre: archivo.name, motivo: mensajeError(causa, "No se pudo subir el archivo.") });
      }
      setResultados([...aceptados]);
      setRechazados([...fallidos]);
    }
    setEnviando(null);
    setElegidos([]);
    if (entradaRef.current) {
      entradaRef.current.value = "";
    }
    await actualizar();
  };

  const eliminar = async (nombre: string) => {
    if (!window.confirm(`¿Eliminar ${nombre}? Si existe una versión incluida con la aplicación, se volverá a usar esa.`)) {
      return;
    }
    setError("");
    try {
      await experimentacionService.eliminarArchivo(nombre);
      await actualizar();
    } catch (causa) {
      setError(mensajeError(causa, "No se pudo eliminar el archivo."));
    }
  };

  const visibles = useMemo(
    () => archivos.filter((candidato) => filtro === "TODOS" || tipoDe(candidato.nombre) === filtro),
    [archivos, filtro],
  );
  const subidos = archivos.filter((candidato) => candidato.subido).length;

  // Avisa si algún nombre no sigue la convención (del tipo elegido o de ninguno).
  const malNombrados = elegidos.filter((archivo) => {
    const detectado = tipoDe(archivo.name.toLowerCase());
    return detectado === null || (tipo !== "AUTO" && detectado !== tipo);
  });
  const avisoNombre =
    malNombrados.length > 0
      ? `${malNombrados.map((archivo) => archivo.name).join(", ")} no sigue${malNombrados.length > 1 ? "n" : ""} la convención ` +
        (elegido ? elegido.convencion : "ventas.aaaamm.txt, bloqueo.aamm.txt o mant.preventivo.mm.mm.txt") +
        ": se rechazará."
      : "";

  return (
    <section className="tarjeta archivos-cliente">
      <header className="tarjeta__encabezado">
        <div>
          <h2 className="tarjeta__titulo">Archivos del cliente</h2>
          <p className="tarjeta__contexto">
            {archivos.length} archivos disponibles · {subidos} subidos desde el visualizador. Un archivo subido con el
            mismo nombre que uno incluido lo reemplaza.
          </p>
        </div>
        <Boton variante="fantasma" soloIcono icono={<RefreshCw size={15} />} aria-label="Actualizar" onClick={() => void actualizar()} />
      </header>

      <div className="tarjeta__cuerpo archivos-cliente__cuerpo">
        {esAdmin ? (
          <form className="archivos-cliente__formulario" onSubmit={subir}>
            <label>
              <span>Tipo de archivo</span>
              <select value={tipo} onChange={(evento) => setTipo(evento.target.value as TipoArchivoDatos | "AUTO")}>
                <option value="AUTO">Detectar por el nombre</option>
                {TIPOS.map((opcion) => (
                  <option key={opcion.valor} value={opcion.valor}>
                    {opcion.etiqueta}
                  </option>
                ))}
              </select>
            </label>
            <label>
              <span>
                Archivos <small>({elegido ? elegido.convencion : "puede elegir varios a la vez"})</small>
              </span>
              <input
                ref={entradaRef}
                type="file"
                multiple
                accept=".txt,text/plain"
                onChange={(evento) => setElegidos(Array.from(evento.target.files ?? []))}
              />
            </label>
            <Boton variante="accion" type="submit" icono={<FileUp size={15} />} disabled={elegidos.length === 0 || enviando !== null}>
              {enviando ? `Validando ${enviando}…` : elegidos.length > 1 ? `Subir ${elegidos.length} archivos` : "Subir y validar"}
            </Boton>
            <p className="archivos-cliente__ayuda texto-tenue">
              {elegido ? (
                <>
                  Formato de cada línea: <code>{elegido.formato}</code>.
                </>
              ) : (
                <>
                  Ventas <code>ventas.aaaamm.txt</code>, bloqueos <code>bloqueo.aamm.txt</code> y mantenimiento{" "}
                  <code>mant.preventivo.mm.mm.txt</code>.
                </>
              )}{" "}
              Cada archivo se lee completo antes de guardarse; si ninguna línea es válida, no reemplaza nada.
            </p>
            {avisoNombre && <p className="archivos-cliente__aviso">{avisoNombre}</p>}
          </form>
        ) : (
          <p className="texto-tenue">Solo un administrador puede subir archivos nuevos. Aquí puede consultar los disponibles.</p>
        )}

        {error && (
          <p className="archivos-cliente__aviso" role="alert">
            {error}
          </p>
        )}
        {resultados.map((resultado) => (
          <div key={resultado.nombre} className="archivos-cliente__resultado" role="status">
            <strong>{resultado.nombre}</strong> {resultado.reemplazaAnterior ? "reemplazó al anterior" : "quedó disponible"}:{" "}
            {resultado.registrosAceptados} de {resultado.registrosLeidos} líneas aceptadas
            {resultado.registrosRechazados > 0 ? `, ${resultado.registrosRechazados} rechazadas` : ""}.
            {resultado.detalleRechazos.length > 0 && (
              <ul>
                {resultado.detalleRechazos.map((motivo) => (
                  <li key={motivo}>{motivo}</li>
                ))}
              </ul>
            )}
          </div>
        ))}
        {rechazados.map((rechazo) => (
          <p key={rechazo.nombre} className="archivos-cliente__aviso" role="alert">
            <strong>{rechazo.nombre}</strong>: {rechazo.motivo}
          </p>
        ))}

        <div className="archivos-cliente__filtros" role="group" aria-label="Filtrar por tipo">
          {(["TODOS", "VENTAS", "BLOQUEOS", "MANTENIMIENTO"] as const).map((opcion) => (
            <button
              key={opcion}
              type="button"
              className={filtro === opcion ? "archivos-cliente__filtro--activo" : ""}
              onClick={() => setFiltro(opcion)}
            >
              {opcion === "TODOS" ? "Todos" : TIPOS.find((t) => t.valor === opcion)!.etiqueta}
            </button>
          ))}
        </div>
        <ul className="archivos-cliente__lista">
          {visibles.map((candidato) => (
            <li key={candidato.nombre}>
              <span className="cifra">{candidato.nombre}</span>
              <span className={`archivos-cliente__origen ${candidato.subido ? "archivos-cliente__origen--subido" : ""}`}>
                {candidato.subido ? "Subido" : "Incluido"}
              </span>
              <span className="texto-tenue cifra">{kb(candidato.tamanoBytes)}</span>
              {esAdmin && candidato.subido ? (
                <Boton
                  variante="fantasma"
                  soloIcono
                  icono={<Trash2 size={14} />}
                  aria-label={`Eliminar ${candidato.nombre}`}
                  title="Eliminar este archivo subido"
                  onClick={() => void eliminar(candidato.nombre)}
                />
              ) : (
                <span />
              )}
            </li>
          ))}
        </ul>
      </div>
    </section>
  );
};

export default ArchivosCliente;
