import { useCallback, useEffect } from "react";
import { useSimulacionStore } from "../store/simulacionStore";

/**
 * Vista del mapa a tamaño completo (observación del docente): oculta la
 * cabecera, la barra de la línea de tiempo, los paneles y el menú lateral, y
 * pide al navegador la pantalla completa. Se sale con el botón flotante o
 * con Esc; al dejar la página se restablece la vista normal.
 */
export function useMapaCompleto(): { activo: boolean; alternar: () => void } {
  const activo = useSimulacionStore((estado) => estado.mapaCompleto);
  const setMapaCompleto = useSimulacionStore((estado) => estado.setMapaCompleto);

  useEffect(() => () => setMapaCompleto(false), [setMapaCompleto]);

  useEffect(() => {
    if (!activo) {
      return;
    }
    const alSalirDePantallaCompleta = () => {
      if (!document.fullscreenElement) {
        setMapaCompleto(false);
      }
    };
    const alPulsar = (evento: KeyboardEvent) => {
      if (evento.key === "Escape") {
        setMapaCompleto(false);
      }
    };
    document.addEventListener("fullscreenchange", alSalirDePantallaCompleta);
    window.addEventListener("keydown", alPulsar);
    return () => {
      document.removeEventListener("fullscreenchange", alSalirDePantallaCompleta);
      window.removeEventListener("keydown", alPulsar);
    };
  }, [activo, setMapaCompleto]);

  const alternar = useCallback(() => {
    if (activo) {
      setMapaCompleto(false);
      if (document.fullscreenElement) {
        void document.exitFullscreen().catch(() => undefined);
      }
      return;
    }
    setMapaCompleto(true);
    // Si el navegador no concede la pantalla completa, la vista igual ocupa toda la ventana.
    void document.documentElement.requestFullscreen?.().catch(() => undefined);
  }, [activo, setMapaCompleto]);

  return { activo, alternar };
}
