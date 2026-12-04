/**
 * Piloto automático del modo grabación: maneja la interfaz como lo haría una
 * persona (mueve un cursor visible, hace clic, escribe, elige opciones y
 * adjunta archivos) para grabar los videos del curso sin intervención.
 *
 * Solo usa la interfaz que ya existe: los valores se escriben con el setter
 * nativo del control y el evento que React escucha, igual que el teclado.
 */

export class GrabacionCancelada extends Error {
  constructor() {
    super("Grabación detenida");
  }
}

export type Objetivo = Element | null | (() => Element | null);

const resolver = (objetivo: Objetivo): Element | null => (typeof objetivo === "function" ? objetivo() : objetivo);

const visible = (elemento: Element) => elemento.getClientRects().length > 0;

const normalizar = (texto: string | null | undefined) => (texto ?? "").replace(/\s+/g, " ").trim();

// ------------------------------------------------------------------ buscadores

/** Botón, enlace o pestaña visible cuyo texto (o aria-label) contiene `texto`. */
export function boton(texto: string, dentro: Document | Element = document): HTMLElement | null {
  const candidatos = dentro.querySelectorAll<HTMLElement>("button, a, [role='tab']");
  for (const candidato of candidatos) {
    const rotulo = `${normalizar(candidato.textContent)} ${candidato.getAttribute("aria-label") ?? ""}`;
    if (visible(candidato) && rotulo.includes(texto)) {
      return candidato;
    }
  }
  return null;
}

/** Control (input o select) de un campo por el texto de su etiqueta. */
export function campo(etiqueta: string, dentro: Document | Element = document): HTMLInputElement | HTMLSelectElement | null {
  const etiquetas = dentro.querySelectorAll<HTMLLabelElement>("label");
  for (const label of etiquetas) {
    const rotulo = label.querySelector("span");
    if (rotulo && normalizar(rotulo.textContent) === etiqueta && visible(label)) {
      return label.querySelector("input, select");
    }
  }
  return null;
}

/** Primer elemento visible que cumple el selector. */
export function elemento<T extends Element = HTMLElement>(selector: string, dentro: Document | Element = document): T | null {
  for (const candidato of dentro.querySelectorAll<T>(selector)) {
    if (visible(candidato)) {
      return candidato;
    }
  }
  return null;
}

/** Elemento visible del selector cuyo texto contiene `texto`. */
export function conTexto<T extends Element = HTMLElement>(selector: string, texto: string): T | null {
  for (const candidato of document.querySelectorAll<T>(selector)) {
    if (visible(candidato) && normalizar(candidato.textContent).includes(texto)) {
      return candidato;
    }
  }
  return null;
}

// ------------------------------------------------------------------ cursor

const CURSOR_SVG =
  '<svg width="26" height="26" viewBox="0 0 24 24" aria-hidden="true">' +
  '<path d="M4 2.5 L4 19.5 L8.6 15.4 L11.6 22 L14.6 20.6 L11.7 14.2 L18 14.2 Z" fill="#111827" stroke="#ffffff" stroke-width="1.6" stroke-linejoin="round"/>' +
  "</svg>";

class Cursor {
  private nodo: HTMLDivElement | null = null;
  private x = window.innerWidth / 2;
  private y = window.innerHeight / 2;

  mostrar() {
    if (this.nodo) return;
    const nodo = document.createElement("div");
    nodo.className = "grabacion-cursor";
    nodo.innerHTML = CURSOR_SVG;
    nodo.style.transform = `translate(${this.x}px, ${this.y}px)`;
    document.body.appendChild(nodo);
    document.body.classList.add("grabando");
    this.nodo = nodo;
  }

  ocultar() {
    this.nodo?.remove();
    this.nodo = null;
    document.body.classList.remove("grabando");
  }

  /** Lleva el cursor a un punto; la duración crece con la distancia. */
  mover(x: number, y: number): number {
    const distancia = Math.hypot(x - this.x, y - this.y);
    const duracion = Math.round(Math.min(950, Math.max(280, distancia * 0.9)));
    if (this.nodo) {
      this.nodo.style.transitionDuration = `${duracion}ms`;
      this.nodo.style.transform = `translate(${x}px, ${y}px)`;
    }
    this.x = x;
    this.y = y;
    return duracion;
  }

  pulsar() {
    if (!this.nodo) return;
    this.nodo.classList.remove("grabacion-cursor--clic");
    // Reinicia la animación del clic.
    void this.nodo.offsetWidth;
    this.nodo.classList.add("grabacion-cursor--clic");
  }
}

// ------------------------------------------------------------------ piloto

const asignarValor = (control: HTMLInputElement | HTMLSelectElement | HTMLTextAreaElement, valor: string) => {
  const prototipo = Object.getPrototypeOf(control) as object;
  const setter = Object.getOwnPropertyDescriptor(prototipo, "value")?.set;
  if (setter) {
    setter.call(control, valor);
  } else {
    control.value = valor;
  }
};

export class Piloto {
  readonly cursor = new Cursor();

  constructor(
    private readonly senal: AbortSignal,
    private readonly navegarRuta: (ruta: string) => void,
  ) {}

  private verificar() {
    if (this.senal.aborted) {
      throw new GrabacionCancelada();
    }
  }

  esperar(ms: number): Promise<void> {
    this.verificar();
    return new Promise((resolve, reject) => {
      const temporizador = window.setTimeout(() => {
        this.senal.removeEventListener("abort", alAbortar);
        resolve();
      }, ms);
      const alAbortar = () => {
        window.clearTimeout(temporizador);
        reject(new GrabacionCancelada());
      };
      this.senal.addEventListener("abort", alAbortar, { once: true });
    });
  }

  /** Espera hasta que la condición devuelva algo verdadero. */
  async esperarA<T>(condicion: () => T | null | undefined | false, maximoMs = 30_000, descripcion = "la pantalla"): Promise<T> {
    const limite = Date.now() + maximoMs;
    for (;;) {
      const valor = condicion();
      if (valor) {
        return valor;
      }
      if (Date.now() > limite) {
        throw new Error(`Se esperó demasiado por ${descripcion}`);
      }
      await this.esperar(150);
    }
  }

  async encontrar(objetivo: Objetivo, descripcion: string, maximoMs = 15_000): Promise<Element> {
    return this.esperarA(() => resolver(objetivo), maximoMs, descripcion);
  }

  /** Cambia de pantalla sin mostrarlo (antes de empezar a grabar). */
  navegarSinCursor(ruta: string) {
    this.navegarRuta(ruta);
  }

  /** Desplaza el elemento a la vista si hace falta. */
  async desplazar(objetivo: Objetivo, descripcion = "el elemento") {
    const destino = await this.encontrar(objetivo, descripcion);
    const caja = destino.getBoundingClientRect();
    const fuera = caja.top < 60 || caja.bottom > window.innerHeight - 40;
    if (fuera) {
      destino.scrollIntoView({ block: "center", behavior: "smooth" });
      await this.esperar(400);
      // Espera a que el desplazamiento suave termine (la posición deja de cambiar).
      let anterior = Number.NaN;
      for (let intento = 0; intento < 20; intento++) {
        const actual = destino.getBoundingClientRect().top;
        if (Math.abs(actual - anterior) < 1) break;
        anterior = actual;
        await this.esperar(100);
      }
    }
    return destino;
  }

  /** Lleva el cursor al centro del elemento. */
  async sobrevolar(objetivo: Objetivo, msQuieto = 0, descripcion = "el elemento") {
    const destino = await this.desplazar(objetivo, descripcion);
    const caja = destino.getBoundingClientRect();
    const duracion = this.cursor.mover(caja.left + Math.min(caja.width / 2, 120), caja.top + caja.height / 2);
    await this.esperar(duracion + 60);
    if (msQuieto > 0) {
      await this.esperar(msQuieto);
    }
    return destino;
  }

  /** Mueve el cursor hasta un punto relativo de un elemento (0–1 en cada eje). */
  async apuntar(objetivo: Objetivo, fx: number, fy: number, descripcion = "el elemento") {
    const destino = await this.desplazar(objetivo, descripcion);
    const caja = destino.getBoundingClientRect();
    const duracion = this.cursor.mover(caja.left + caja.width * fx, caja.top + caja.height * fy);
    await this.esperar(duracion + 60);
    return destino;
  }

  async clic(objetivo: Objetivo, descripcion = "el botón", opciones: { confirmar?: boolean } = {}) {
    const destino = await this.sobrevolar(objetivo, 120, descripcion);
    this.cursor.pulsar();
    await this.esperar(140);
    const confirmarOriginal = window.confirm;
    if (opciones.confirmar) {
      window.confirm = () => true;
    }
    try {
      if (destino instanceof HTMLElement) {
        destino.click();
      } else {
        destino.dispatchEvent(new MouseEvent("click", { bubbles: true, cancelable: true, view: window }));
      }
    } finally {
      window.confirm = confirmarOriginal;
    }
    await this.esperar(260);
  }

  /** Ir a una pantalla con el menú lateral, como lo haría el usuario. */
  async ir(ruta: string, etiqueta: string) {
    const enlace = () => document.querySelector<HTMLAnchorElement>(`.navside__modulos a[href="${ruta}"]`) ?? boton(etiqueta);
    await this.clic(enlace, `el menú «${etiqueta}»`);
    await this.esperarA(() => window.location.pathname === ruta, 8_000, `la pantalla ${etiqueta}`);
    await this.esperar(500);
  }

  /** Escribe un texto tecla por tecla; con `enviar`, lo confirma como si se pulsara Enter. */
  async escribir(
    objetivo: Objetivo,
    texto: string,
    descripcion = "el campo",
    opciones: { enviar?: boolean; msPorTecla?: number } = {},
  ) {
    await this.clic(objetivo, descripcion);
    const control = resolver(objetivo) as HTMLInputElement | null;
    if (!control) {
      throw new Error(`No se encontró ${descripcion}`);
    }
    control.focus();
    asignarValor(control, "");
    control.dispatchEvent(new Event("input", { bubbles: true }));
    const pausa = opciones.msPorTecla ?? 38;
    for (let indice = 1; indice <= texto.length; indice++) {
      asignarValor(control, texto.slice(0, indice));
      control.dispatchEvent(new Event("input", { bubbles: true }));
      await this.esperar(pausa);
    }
    if (opciones.enviar) {
      await this.esperar(250);
      control.form?.requestSubmit();
    }
    await this.esperar(200);
  }

  /** Elige una opción de una lista desplegable por su valor. */
  async elegir(objetivo: Objetivo, valor: string, descripcion = "la lista") {
    await this.clic(objetivo, descripcion);
    const lista = resolver(objetivo) as HTMLSelectElement | null;
    if (!lista) {
      throw new Error(`No se encontró ${descripcion}`);
    }
    await this.esperar(350);
    asignarValor(lista, valor);
    lista.dispatchEvent(new Event("change", { bubbles: true }));
    lista.blur();
    await this.esperar(300);
  }

  /** Adjunta un archivo de texto en un selector de archivos. */
  async adjuntar(objetivo: Objetivo, nombre: string, contenido: string, descripcion = "el selector de archivos") {
    await this.clic(objetivo, descripcion);
    const entrada = resolver(objetivo) as HTMLInputElement | null;
    if (!entrada) {
      throw new Error(`No se encontró ${descripcion}`);
    }
    const transferencia = new DataTransfer();
    transferencia.items.add(new File([contenido], nombre, { type: "text/plain" }));
    entrada.files = transferencia.files;
    entrada.dispatchEvent(new Event("change", { bubbles: true }));
    await this.esperar(500);
  }

  /** Desplaza el contenido de un panel poco a poco, como con la rueda del ratón. */
  async recorrer(objetivo: Objetivo, pixeles: number, ms: number, descripcion = "el panel") {
    const panel = (await this.sobrevolar(objetivo, 0, descripcion)) as HTMLElement;
    const pasos = Math.max(1, Math.round(ms / 60));
    for (let paso = 0; paso < pasos; paso++) {
      panel.scrollTop += pixeles / pasos;
      await this.esperar(60);
    }
  }
}
