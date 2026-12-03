import { Minimize, Pause, Play } from "lucide-react";
import { fechaSimulada } from "../comunes/RelojSimulacion";
import "./BarraMapaCompleto.css";

interface BarraMapaCompletoProps {
  onSalir: () => void;
  /** Reloj y reproducción mínimos para no perder el hilo con el mapa a pantalla completa. */
  minutoActual: number;
  anio?: number;
  mes?: number;
  reproduciendo?: boolean;
  onAlternarReproduccion?: () => void;
}

/** Controles mínimos flotantes cuando el mapa ocupa toda la pantalla. */
const BarraMapaCompleto = ({
  onSalir,
  minutoActual,
  anio,
  mes,
  reproduciendo,
  onAlternarReproduccion,
}: BarraMapaCompletoProps) => (
  <div className="barra-mapa-completo" role="toolbar" aria-label="Controles del mapa a pantalla completa">
    <button type="button" onClick={onSalir} title="Salir de la vista de mapa completo (Esc)">
      <Minimize size={15} aria-hidden />
      Salir
    </button>
    {onAlternarReproduccion && (
      <button
        type="button"
        onClick={onAlternarReproduccion}
        aria-label={reproduciendo ? "Pausar" : "Reproducir"}
        title={reproduciendo ? "Pausar" : "Reproducir"}
      >
        {reproduciendo ? <Pause size={15} aria-hidden /> : <Play size={15} aria-hidden />}
      </button>
    )}
    {anio && mes && <span className="barra-mapa-completo__reloj cifra">{fechaSimulada(anio, mes, minutoActual)}</span>}
  </div>
);

export default BarraMapaCompleto;
