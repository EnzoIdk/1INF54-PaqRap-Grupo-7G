import { useCallback, useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { CircleStop, Clapperboard, RotateCcw, X } from "lucide-react";
import { experimentacionService } from "../services/experimentacionService";
import type { ConjuntoDatos } from "../types/Experimentacion";
import { GrabacionCancelada, Piloto } from "./piloto";
import {
  buscarMesColapso,
  buscarMesSemanal,
  grabarColapso,
  grabarDiaADia,
  grabarSemanal,
  hayDemostracionPendiente,
  restaurarOperacionReal,
  type MesColapso,
} from "./guiones";
import "./ModoGrabacion.css";

type Video = "SEMANAL" | "DIA_A_DIA" | "COLAPSO";

const VIDEOS: { id: Video; titulo: string; duracion: string; archivo: string }[] = [
  { id: "SEMANAL", titulo: "1 · Simulación semanal", duracion: "≈ 2 min", archivo: "26.2.H0983.Eq7G.1.simulacion.semanal.mp4" },
  {
    id: "DIA_A_DIA",
    titulo: "2 · Operaciones día a día",
    duracion: "≈ 3 min",
    archivo: "26.2.H0983.Eq7G.2.operaciones.día.a.día.mp4",
  },
  { id: "COLAPSO", titulo: "3 · Simulación al colapso", duracion: "≈ 2 min", archivo: "26.2.H0983.Eq7G.3.simulacion.colapso.mp4" },
];

const MESES = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"];

/** «ventas.202606.txt» → «junio 2026». */
const nombreMes = (archivoVentas: string) =>
  `${MESES[Number(archivoVentas.slice(11, 13)) - 1] ?? ""} ${archivoVentas.slice(7, 11)}`;

/**
 * Modo grabación (solo administrador): un panel oculto que, al elegir un
 * video, se esconde y deja que la aplicación se maneje sola con un cursor
 * visible, para grabar la pantalla y poner la voz después. Se abre con
 * Ctrl + Alt + G o con «?grabacion» en la dirección; Esc detiene la grabación.
 */
const ModoGrabacion = () => {
  const navegar = useNavigate();
  const ubicacion = useLocation();
  const [abierto, setAbierto] = useState(() => new URLSearchParams(window.location.search).has("grabacion"));
  const [ejecutando, setEjecutando] = useState(false);
  const [error, setError] = useState("");
  const [aviso, setAviso] = useState("");
  const [conjuntos, setConjuntos] = useState<ConjuntoDatos[]>([]);
  const [aceleracion, setAceleracion] = useState(60);
  const [mesColapso, setMesColapso] = useState<MesColapso | null>(null);
  const [mesSemanal, setMesSemanal] = useState<string | null>(null);
  const [estadoColapso, setEstadoColapso] = useState("");
  const [pendiente, setPendiente] = useState(() => hayDemostracionPendiente());
  const controlRef = useRef<AbortController | null>(null);
  const buscandoRef = useRef(false);
  const [buscando, setBuscando] = useState(false);

  // Ctrl + Alt + G abre o cierra el panel; Esc detiene una grabación en curso.
  useEffect(() => {
    const alPulsar = (evento: KeyboardEvent) => {
      if (evento.key === "Escape" && controlRef.current) {
        controlRef.current.abort();
        return;
      }
      // Con teclado en español Ctrl + Alt actúa como AltGr: se reconoce la tecla física G.
      const esG = evento.code === "KeyG" || evento.key.toLowerCase() === "g";
      if (evento.ctrlKey && evento.altKey && esG && !controlRef.current) {
        evento.preventDefault();
        setAbierto((previo) => !previo);
      }
    };
    window.addEventListener("keydown", alPulsar);
    return () => window.removeEventListener("keydown", alPulsar);
  }, []);

  useEffect(() => {
    if (new URLSearchParams(ubicacion.search).has("grabacion") && !controlRef.current) {
      setAbierto(true);
    }
  }, [ubicacion.search]);

  // Al abrir: archivos disponibles y, sin mostrarlo, el mes cuyo colapso sirve para el video.
  useEffect(() => {
    if (!abierto) return;
    const demostracionPendiente = hayDemostracionPendiente();
    setPendiente(demostracionPendiente);
    let vigente = true;
    void (async () => {
      let busco = false;
      try {
        const lista = await experimentacionService.listarConjuntos();
        if (!vigente) return;
        setConjuntos(lista);
        if (mesColapso || buscandoRef.current) return;
        // Con la flota cambiada por el video 2 la fecha no sería la que se grabará.
        if (demostracionPendiente) {
          setEstadoColapso("Pulse «Restaurar operación real» para calcular la fecha de colapso.");
          return;
        }
        buscandoRef.current = true;
        busco = true;
        setBuscando(true);
        setEstadoColapso("Eligiendo el mes de la simulación semanal…");
        setMesSemanal(await buscarMesSemanal(lista));
        const encontrado = await buscarMesColapso(lista, (texto) => setEstadoColapso(texto));
        // Aunque el panel se haya cerrado mientras tanto, el resultado sirve al volver a abrirlo.
        setMesColapso(encontrado);
        setEstadoColapso(encontrado ? "" : "Ningún mes cargado colapsa a partir del día 3 con la configuración actual.");
      } catch {
        setEstadoColapso("No se pudo calcular la fecha de colapso; revise la conexión y vuelva a abrir el panel.");
      } finally {
        if (busco) {
          buscandoRef.current = false;
          setBuscando(false);
        }
      }
    })();
    return () => {
      vigente = false;
    };
  }, [abierto, mesColapso, pendiente]);

  const grabar = useCallback(
    async (video: Video) => {
      if (video === "COLAPSO" && !mesColapso) return;
      setError("");
      setAviso("");
      setAbierto(false);
      setEjecutando(true);
      const control = new AbortController();
      controlRef.current = control;
      const piloto = new Piloto(control.signal, (ruta) => navegar(ruta));
      try {
        await piloto.esperar(700);
        if (video === "SEMANAL") {
          await grabarSemanal(piloto, conjuntos, mesSemanal);
        } else if (video === "DIA_A_DIA") {
          await grabarDiaADia(piloto, aceleracion);
          setAviso("La operación quedó acelerada con pedidos de demostración: al terminar de grabar, pulse «Restaurar operación real».");
        } else if (mesColapso) {
          await grabarColapso(piloto, mesColapso);
        }
      } catch (causa) {
        if (!(causa instanceof GrabacionCancelada)) {
          setError(causa instanceof Error ? causa.message : "La grabación se detuvo por un error.");
          setAbierto(true);
        }
      } finally {
        piloto.cursor.ocultar();
        controlRef.current = null;
        setEjecutando(false);
        setPendiente(hayDemostracionPendiente());
      }
    },
    [aceleracion, conjuntos, mesColapso, mesSemanal, navegar],
  );

  const restaurar = async () => {
    setError("");
    try {
      await restaurarOperacionReal();
      setPendiente(false);
      setAviso("Operación real restaurada: hora real, tabla de pedidos limpia y parámetros originales.");
    } catch (causa) {
      setError(causa instanceof Error ? causa.message : "No se pudo restaurar la operación.");
    }
  };

  if (ejecutando || !abierto) {
    return null;
  }

  const fechaColapso = mesColapso
    ? `${nombreMes(mesColapso.archivoVentas)} · colapso el ${mesColapso.fechaHoraColapso}`
    : estadoColapso || "Calculando la fecha de colapso…";

  return (
    <aside className="grabacion" aria-label="Modo grabación">
      <header className="grabacion__cabecera">
        <Clapperboard size={18} aria-hidden />
        <h2>Modo grabación</h2>
        <button type="button" className="grabacion__cerrar" aria-label="Cerrar" onClick={() => setAbierto(false)}>
          <X size={16} aria-hidden />
        </button>
      </header>

      <ol className="grabacion__pasos">
        <li>Empiecen a grabar la pantalla (sin audio).</li>
        <li>Elijan el video: este panel se oculta y la aplicación se maneja sola.</li>
        <li>Esc detiene la grabación. Ctrl + Alt + G vuelve a abrir este panel.</li>
      </ol>

      {error && <p className="grabacion__error">{error}</p>}
      {aviso && <p className="grabacion__aviso">{aviso}</p>}

      <ul className="grabacion__videos">
        {VIDEOS.map((video) => (
          <li key={video.id}>
            <button
              type="button"
              className="grabacion__video"
              disabled={buscando || (video.id === "COLAPSO" && !mesColapso)}
              title={buscando ? "Espere a que se elijan los meses de los videos" : undefined}
              onClick={() => void grabar(video.id)}
            >
              <span className="grabacion__titulo">{video.titulo}</span>
              <span className="grabacion__duracion">{video.duracion}</span>
            </button>
            <code className="grabacion__archivo">{video.archivo}</code>
            {video.id === "DIA_A_DIA" && (
              <label className="grabacion__opcion">
                Reloj acelerado
                <select value={aceleracion} onChange={(evento) => setAceleracion(Number(evento.target.value))}>
                  <option value={30}>× 30 (1 h en 2 min)</option>
                  <option value={60}>× 60 (1 h en 1 min)</option>
                  <option value={120}>× 120 (1 h en 30 s)</option>
                </select>
              </label>
            )}
            {video.id === "SEMANAL" && mesSemanal && (
              <span className="grabacion__detalle">{nombreMes(mesSemanal)} · 5 días desde el día 1, 07:00</span>
            )}
            {video.id === "COLAPSO" && <span className="grabacion__detalle">{fechaColapso}</span>}
          </li>
        ))}
      </ul>

      {pendiente && (
        <button type="button" className="grabacion__restaurar" onClick={() => void restaurar()}>
          <RotateCcw size={14} aria-hidden />
          Restaurar operación real
        </button>
      )}
      <p className="grabacion__pie">
        <CircleStop size={12} aria-hidden /> El guion para narrar está en demo/GUION-VIDEOS.md
      </p>
    </aside>
  );
};

export default ModoGrabacion;
