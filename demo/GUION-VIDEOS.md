# Guion de los videos de escenarios (Sw en vivo)

Tres videos en MP4, de menos de 75 MB cada uno:

| # | Video | Duración máx. | Nombre del archivo |
|---|-------|---------------|--------------------|
| 1 | Simulación semanal (5 días) | 2 min | `26.2.H0983.Eq7G.1.simulacion.semanal.mp4` |
| 2 | Operaciones día a día | 3 min | `26.2.H0983.Eq7G.2.operaciones.día.a.día.mp4` |
| 3 | Simulación al colapso | 2 min | `26.2.H0983.Eq7G.3.simulacion.colapso.mp4` |

Asunto del correo: **"Video de Sw en vivo - Simulación Semanal, Operaciones día a día y Colapso Final"**.

Reglas para los tres videos:

- Hablan los 3 integrantes (**I1**, **I2** e **I3** en este guion).
- Cada uno habla **al menos 20 s**, con la **cámara abierta**.
- Cada uno empieza diciendo su **nombre y apellido**.

---

## Cómo se graba: modo grabación (la aplicación se maneja sola)

La aplicación tiene un **modo grabación**, visible solo para el administrador. Al elegir un video, la
aplicación hace sola los pasos de ese video, con un cursor visible, como si lo estuvieran operando. Primero
se graba la pantalla **sin audio** y después se pone la voz y la cámara encima.

### 1. Grabar la pantalla (sin audio)

1. Abran el sistema desplegado en **Chrome** e inicien sesión como **administrador**. Pongan el zoom del
   navegador en 100 % y la ventana en pantalla completa (F11).
2. Abran el panel de una de estas dos formas:
   - Agreguen `?grabacion` al final de la dirección (por ejemplo `https://<servidor>/?grabacion`).
   - Pulsen **Ctrl + Alt + G**.
3. Esperen unos segundos, hasta que el panel muestre los meses que eligió:
   - Para la semanal, el primer mes cuya semana se atiende completa (normalmente **junio 2026**).
   - Para el colapso, el mes y la fecha de colapso (con la flota de fábrica: **agosto 2026 · colapso el 05/08/2026 14:03**).
4. Empiecen a grabar la pantalla **sin audio**, con OBS Studio o con la Xbox Game Bar (Win + Alt + R).
5. Pulsen el video que quieren grabar:
   - El panel se oculta y la aplicación se maneja sola.
   - Cuando el cursor desaparece, el video terminó: detengan la grabación.
   - **Esc** detiene el video a mitad de camino.
6. Para grabar el siguiente video, vuelvan a abrir el panel con **Ctrl + Alt + G**.

> **Importante**
>
> - Mientras graban, **la ventana de Chrome debe estar al frente**, sin minimizar ni tapar por otra ventana.
>   Si queda tapada, el navegador frena la animación y el video sale lento.
> - El **video 2 acelera la operación día a día compartida**: el reloj del servidor corre ×60 para *todos*
>   los usuarios conectados, y la tabla de pedidos se limpia. Grábenlo cuando nadie más esté usando el
>   sistema.
> - Al terminar el video 2, abran el panel y pulsen **«Restaurar operación real»**. Esto vuelve la hora real,
>   limpia los pedidos de demostración y devuelve la flota original (el video sube los autos en 5).
> - Los videos 1 y 3 restauran la operación solos si quedó pendiente. Si el panel dice «Pulse Restaurar…»,
>   la fecha de colapso todavía no está calculada.

### 2. Poner la voz y la cámara

Hay dos formas:

- **Zoom o Meet (la más simple).** Uno comparte la pantalla y reproduce el video grabado en pantalla
  completa. Cada integrante prende su cámara y habla cuando le toca, según la tabla de su video. Graben la
  reunión en vista de orador.
- **OBS Studio.** Armen una escena con una «Fuente multimedia» (el video grabado), la cámara en una esquina
  y el micrófono, y graben la escena mientras narran.

Los textos son sugerencias: díganlos con sus palabras y lean las cifras que salgan en pantalla. Los tiempos
de las tablas son aproximados. El cálculo del plan (al pulsar «Ejecutar») toma unos segundos que pueden
recortar o narrar encima.

---

## Video 1 · Simulación semanal (≈ 1 min 50 s)

**Lo que hace la aplicación:**

1. Abre la Consola de Simulación, pestaña **Simulación 5 días**.
2. Configura el mes elegido, día 1, 07:00 y algoritmo **I-ACO**, y pulsa **Ejecutar**.
3. Reproduce los 5 días a **120 min/s** (un minuto de video). Mientras tanto abre la **Leyenda**, el panel de
   **Almacenes** y las pestañas **Flota** y **Pedidos**.
4. Al terminar los 5 días abre el **reporte** y lo recorre.

| Tiempo | En pantalla | Habla | Texto sugerido |
|--------|-------------|-------|----------------|
| 0:00–0:25 | Consola: 5 días, mes, día 1, 07:00, I-ACO, **Ejecutar** | **I1** | "Soy *Nombre Apellido*. Configuramos la simulación semanal: cinco días a partir del 1 de junio, con tres turnos de 8 horas por día. El planificador I-ACO resuelve cada turno y se replanifica con los pedidos que van llegando." |
| 0:25–1:20 | Mapa a 120 min/s, Leyenda, Almacenes, Flota, Pedidos | **I2** | "Soy *Nombre Apellido*. En el mapa las unidades salen de los almacenes y siguen sus rutas esquivando los bloqueos, que son las líneas rojas. La leyenda explica el semáforo: verde con holgura, ámbar con carga importante y rojo casi lleno, tanto para la flota como para los almacenes. Los intermedios se recargan a medianoche. Los conductores toman una hora de refrigerio, marcada con una taza en la unidad." |
| 1:20–1:50 | Reporte final: indicadores y detalle | **I3** | "Soy *Nombre Apellido*. Al terminar los cinco días, el reporte muestra los pedidos entregados, el porcentaje a tiempo, el costo total, los kilómetros recorridos y el uso de la flota y los almacenes." (Lean las cifras.) |

---

## Video 2 · Operaciones día a día (≈ 2 min 40 s)

**Lo que hace la aplicación:**

1. Pone el reloj del servidor a **×60**: una hora de operación pasa en un minuto. El chip «× 60» se ve junto a
   la hora.
2. Limpia la tabla de pedidos.
3. Registra el bloqueo `01d01h10m-31d23h40m:23,17,28,17`.
4. Ingresa la **ronda 1**: 2 pedidos con el ingreso rápido y 14 por archivo (`ronda1.txt`).
5. Muestra el mapa con las unidades saliendo.
6. Carga la **ronda 2** (`ronda2.txt`, 16 pedidos con plazo de 4 h). Las unidades en ruta **cambian de
   destino**.
7. Sube los autos en 5 desde **Configuración**.
8. Muestra la Flota, la tarjeta de cambios de destino, la columna Entrega y el **Reporte**.

Los mismos pedidos están en [`dia-a-dia/ronda1.txt`](dia-a-dia/ronda1.txt),
[`dia-a-dia/ronda2.txt`](dia-a-dia/ronda2.txt) y [`dia-a-dia/bloqueo.txt`](dia-a-dia/bloqueo.txt), por si
quieren hacerlo a mano.

| Tiempo | En pantalla | Habla | Texto sugerido |
|--------|-------------|-------|----------------|
| 0:00–0:50 | Registro: Limpiar, bloqueo, ingreso rápido, archivo `ronda1.txt`; luego el mapa con el panel Pedidos | **I1** | "Soy *Nombre Apellido*. Para el video, el reloj del servidor corre sesenta veces más rápido: una hora pasa en un minuto. La operación día a día es compartida: los operadores registran pedidos a mano o por archivo, cada uno entra con la hora del servidor, y el plan se recalcula en segundos. También registramos un bloqueo, que las rutas evitan." |
| 0:50–1:25 | Registro: archivo `ronda2.txt`; mapa con las alertas «TAxx cambió de destino» | **I2** | "Soy *Nombre Apellido*. Con las unidades ya en ruta llega una segunda ronda con plazo de 4 horas. Como estos pedidos son más urgentes, las unidades que iban a los pedidos de 36 horas cambian de destino para atenderlos primero, y el sistema avisa cada cambio. Los pedidos que dejan se reasignan sin vencer." |
| 1:25–2:40 | Configuración: Autos +5, Guardar; mapa con el panel Flota; Registro (cambios de destino, columna Entrega); Reporte | **I3** | "Soy *Nombre Apellido*. Los parámetros se cambian en vivo: subimos la flota en cinco autos y, al guardar, la operación se replanifica de inmediato con las nuevas unidades. En el registro se ven los cambios de destino y la hora estimada de entrega de cada pedido. El reporte resume la operación en curso: pedidos, entregas a tiempo y costo." |

---

## Video 3 · Simulación al colapso (≈ 2 min)

**Lo que hace la aplicación:**

1. Abre la Consola de Simulación, pestaña **Simulación hasta el colapso**.
2. Configura el mes del panel, día 1, 07:00 y I-ACO, y pulsa **Ejecutar**.
3. Recorre las cuatro partes, de unos 30 s cada una.

Fecha de colapso con la flota de fábrica (10 autos, 15 motos, 12 bicicletas, semilla `20220954`):

| Dato | Valor |
|------|-------|
| Archivo | `ventas.202608.txt` |
| Colapso | **05/08/2026 a las 14:03 (día 5)** |
| Motivo | El pedido P-0226 (plazo de 4 h) no pudo ser asignado: capacidad de flota desbordada |

Si el panel muestra otra fecha, es porque la flota del servidor es distinta. Usen la que muestre el panel,
que es la que se va a grabar.

| Tiempo | En pantalla | Habla | Texto sugerido |
|--------|-------------|-------|----------------|
| 0:00–0:30 | **Parte 1**: consola, criterio de colapso, **Ejecutar**, inicio de la reproducción | **I1** | "Soy *Nombre Apellido*. La simulación hasta el colapso avanza turno a turno sin detenerse, hasta que la flota ya no puede asegurar que un pedido llegue dentro de su plazo." |
| 0:30–1:00 | **Parte 2**: salta a 24 h antes del colapso y reproduce a 60 min/s | **I2** | "Soy *Nombre Apellido*. Un día antes del colapso, la flota y los almacenes pasan a ámbar y rojo, y crece la cola de pedidos por atender." |
| 1:00–1:35 | **Parte 3**: últimos 100 min a 4 min/s; aparece el **mensaje de colapso** y el reporte automático | **I3** | "Soy *Nombre Apellido*. Aquí el sistema detecta que un pedido ya no puede llegar a tiempo con ninguna unidad y declara el colapso, con su fecha, hora y motivo." |
| 1:35–2:00 | **Parte 4**: **Reporte de la última planificación estable**, con fecha y motivo | **I1** o **I2** | "El reporte de salida muestra la fecha y el motivo del colapso, el tiempo simulado, los pedidos entregados y a tiempo, los que quedaron sin atender y las rutas del último plan estable." |

---

## Edición y peso

Si un video pasa de 75 MB, redúzcanlo con [ffmpeg](https://ffmpeg.org/):

```powershell
ffmpeg -i video.mp4 -c:v libx264 -crf 28 -preset medium -vf scale=1280:-2 -c:a aac -b:a 96k video-reducido.mp4
```

Si queda más pesado, suban `-crf` a 30 o 32.
