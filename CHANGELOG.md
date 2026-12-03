# CHANGELOG

Registro de las versiones entregadas del proyecto PaqRap, conforme a la sección 6.4 del estándar de programación (STD).

## [Unreleased]

### Added (prueba en vivo «Operaciones día a día»)
- **Operación día a día compartida en el servidor.** Todos los empleados ven y alimentan el
  mismo plan: cada pedido se guarda con la hora del servidor, se replanifica en segundos y el
  mapa de tiempo real se actualiza en todos los navegadores (consulta cada 3 s con versión).
  Las unidades ya en ruta conservan su recorrido; si llega un pedido con plazo más corto y una
  unidad en ruta llega antes que cualquier unidad libre, **cambia de destino** con la carga que
  lleva y sus pedidos menos urgentes se reprograman (alerta «cambió de destino» en el mapa).
  Lo que ningún auto alcanza a entregar a tiempo lo toman las motos y bicicletas libres,
  dividiendo el pedido a su capacidad (`R-0017/2.1`, `.2`, …), en vez de esperar al regreso de
  los autos. Prueba: `OperacionDiaADiaIT`.
- **Pantalla «Registro de pedidos»** (`/registro`), independiente del mapa: formulario,
  ingreso rápido `x,y,cliente,cantidad,plazo` + Enter, carga desde archivo, registro de
  bloqueos con el formato del cliente, lista de pedidos de todos los empleados con su unidad y
  entrega estimada, y limpieza de la tabla (ADMIN).

- **Cambio de parámetros durante la operación.** Al guardar (o restablecer) los parámetros en
  Configuración, la operación en tiempo real se replanifica de inmediato con las nuevas
  velocidades, capacidades y flota. Si cambia la capacidad de la unidad más grande, las partes
  que aún no salieron se vuelven a dividir (con autos de 30, un pedido de 90 pasa de 4 a 3
  partes); lo que ya va en camino no se toca. Una unidad retirada de la flota termina su viaje en
  curso y no recibe viajes nuevos.

### Fixed
- Operación en tiempo real: una ruta terminada hace más de un día ya no se olvida mientras su
  pedido tenga partes por entregar (antes la parte ya entregada podía volver a programarse).

### Changed
- Almacenes en el mapa: el anillo del semáforo va más pegado al ícono y la pastilla de stock
  ajusta su ancho al texto, de modo que «1000 u · 100%» ya no se sale del rectángulo.

### Changed (indicaciones de Software en Vivo)
- La solución entregada y desplegada ya no trae la data histórica/proyectada ni los bloqueos:
  los 60 archivos de ventas y los 36 de bloqueos pasan a `datos-cliente/` (solo para
  desarrollo y pruebas, excluidos del zip por `.gitattributes`) y se suben en el sistema
  desplegado. La carga admite varios archivos a la vez y detecta el tipo por el nombre; la
  Consola avisa cuando todavía no hay datos.
- Sin reducción de registros por defecto (rúbrica B15): el tope por turno de 5 días y colapso,
  y el de 1 día, pasan de 60 a 400 (el máximo admitido).
- `deploy/scripts/empaquetar-entrega.sh NN` arma `sol.final.vNN.zip` desde el último commit y
  verifica que no incluya ventas ni bloqueos.

### Fixed (observaciones del docente, diciembre 2026)
- **Averías en todos los escenarios.** Antes, en 5 días y hasta el colapso la avería no tenía
  ningún efecto (la unidad seguía repartiendo) y en 1 día la unidad ni siquiera salía. Ahora
  `GestorAverias` aplica cada avería en su minuto, igual en 1 día, 5 días, colapso y (en el
  navegador) en la operación en tiempo real: si la unidad está en ruta se detiene en el nodo
  donde falló y conserva lo ya entregado; sus rutas durante la avería se cancelan; sus pedidos
  se replanifican con el mismo algoritmo desde ese minuto, empezando por el más crítico; en
  T2/T3 la unidad pasa al almacén central tras un máximo de 4 h en el lugar (Q&A del cliente),
  y una avería que cruza turnos (T2) o dura días (T3) la mantiene fuera en los turnos
  siguientes. Prueba: `AveriasIT`.
- Las rutas aparecen en el mapa recién cuando su unidad sale del almacén y se desvanecen al
  terminar; las programadas se pueden mostrar desde Filtros. La unidad seleccionada adelanta su
  próxima ruta.
- Los pedidos aparecen recién cuando se registran, y los entregados se retiran del mapa dos
  horas después de su entrega.
- **Pedidos descartados con los datos nuevos.** Los archivos de ventas actualizados traen
  cantidades de 1 a 25, pero el lector solo aceptaba hasta 10: se descartaba en silencio el 60 %
  de los pedidos (299 112 de 499 976). Ahora acepta el rango del formato (`qq`, hasta 99) y un
  pedido que no cabe en la unidad más grande (24) se entrega en partes (`P-0001/1`, `P-0001/2`),
  como permite el Q&A; lo mismo con los pedidos registrados por el usuario.

### Added
- Averías más notorias: halo pulsante, etiqueta «⚠ T2 · 1h20» con el tipo y la cuenta
  regresiva, marca del lugar donde quedó la unidad, ruta de rescate en naranja discontinuo,
  alerta con el lugar, los pedidos replanificados, a qué unidades y cuándo vuelve a operar, y
  colores propios por tipo (familia fucsia/morado) que no se confunden con el semáforo.
- Vista de mapa completo: oculta cabecera, línea de tiempo, paneles y menú lateral; solo
  quedan el mapa y un botón flotante para salir (o Esc), con reproducción y reloj mínimos.
- Carga de archivos del cliente (Configuración → Archivos del cliente): un ADMIN sube ventas,
  bloqueos o mantenimiento; el backend lo lee con el mismo lector del planificador, rechaza
  nombres fuera de convención o archivos sin líneas válidas, informa líneas aceptadas y
  rechazadas, y el mes queda disponible en la Consola sin redesplegar. Se guardan en el
  volumen `datos-subidos`.
- Uso de la flota por tipo en Analytics y en el panel de Flota: explica, con los parámetros
  vigentes, por qué un tipo (las bicicletas) sale poco o nada.

### Changed
- Más contraste en la semaforización: anillo grueso del color del semáforo alrededor de cada
  almacén intermedio y pastilla con su stock; anillos de ocupación más gruesos; ámbar y vacío
  más intensos en el tema claro.

### Security
- Límite de intentos en el inicio de sesión: 5 fallos por usuario o 20 por IP en 15 minutos
  bloquean el acceso 15 minutos (`429` con `Retry-After`); antes del bloqueo el mensaje dice
  cuántos intentos quedan. Configurable en `paqrap.seguridad.login`.
- Política de contraseña segura al crear el administrador inicial y cada cuenta: 12 a 72
  caracteres con minúscula, mayúscula, número y símbolo, sin el nombre de usuario, sin
  palabras comunes y sin 4 caracteres iguales seguidos. El frontend muestra las reglas y un
  medidor mientras se escribe.
- La sesión expira tras 30 minutos sin uso; la cookie es `HttpOnly` y `SameSite=Lax`.
- Pruebas: `PoliticaContrasenaTest`, `LimitadorIntentosLoginTest` y `SeguridadLoginIT`
  (MockMvc sobre la cadena de filtros real).

### Added
- Mapa a pantalla completa: zoom con la rueda, botones +/− y doble clic; arrastre para
  desplazarse; ajuste al mapa completo y centrado en la unidad seleccionada. Los paneles de
  monitoreo empiezan contraídos en un riel con contadores (rúbrica E01), la barra lateral
  se contrae a iconos y el botón "Pantalla completa" deja solo el Centro de Control.
- Íconos propios de auto, moto y bicicleta que apuntan hacia donde avanza la unidad
  (derecha, izquierda, arriba o abajo), con tamaños distintos por tipo.
- El mapa se aleja hasta 50 % y queda siempre pegado a los bordes izquierdo y superior;
  muestra el título de los dos ejes. Los almacenes (40 y 34 px) son claramente más grandes
  que los vehículos (19, 17 y 15 px). Cuando varias unidades coinciden en un punto, una
  insignia «+N» lo indica y al pasar el cursor una ficha las lista todas (con un resumen por
  situación si son muchas); cada fila selecciona esa unidad.
- Los indicadores globales y los avisos de entregas van apilados bajo Filtros y Leyenda,
  fuera del área del mapa cuando hay espacio, y la leyenda se despliega completa, sin barras
  de desplazamiento. Con zoom, el mapa se arrastra en cualquier dirección.
- Semáforo + vacío de ocupación en cada unidad (anillo de color; discontinuo si va vacía) y
  en los almacenes; filtros del mapa por tipo y por nivel, compartidos con el panel de flota;
  indicadores globales de ocupación de la flota y del stock de almacenes (G01-G04).
- Averías con color e insignia por tipo, visibles solo mientras duran según su tipo (D10-D13).
- Selección bidireccional mapa-panel de unidades y almacenes (F01, F05). El panel de flota
  ordena por ocupación, busca por código y muestra los envíos y productos de cada unidad; el
  de almacenes muestra envíos en camino, por salir en 4 h y entregados en las últimas 4 h.
- Reloj con los cuatro tiempos: fecha y hora simuladas, tiempo simulado transcurrido, fecha
  y hora actuales de Lima y tiempo real transcurrido.
- Reporte de la última planificación estable al terminar el periodo, al llegar al colapso o
  al cerrar la operación día a día (G08-G10), con impresión y exportación.
- Simulaciones compartidas (C05, C06, G06): cada plan queda disponible para que otros
  navegadores lo abran desde la Consola y lo reproduzcan con su propio reloj y filtros, sin
  volver a ejecutar el planificador. `LimitadorPlanificador` acota las corridas simultáneas
  (una por núcleo) y responde `503` si la espera se alarga.
- Analytics: resumen ejecutivo con hallazgos priorizados (crítico, atención, en orden) y una
  recomendación para cada uno; evolución por día o por franja de 2 h y distribución del
  margen con que llegan las entregas.
- Pruebas de carga y estrés (`pruebas/rendimiento/prueba_carga.py`) y sus resultados en
  `docs/pruebas-rendimiento.md`; diagramas de consumo por bloques y de varios navegadores en
  `docs/arquitectura-simulacion.md` (A22, A23).

### Fixed
- `/api/auth/me` sin sesión responde 401 en vez de 500.
- Los errores con estado explícito (usuario repetido, contraseña débil, sin sesión) llegan
  con su mensaje en lugar de un cuerpo vacío.
- El panel de flota distingue una entrega en curso ("descargando") de una por llegar.

### Fixed (anteriores)
- Ninguna entrega ocurre antes de que su pedido se registre (RF-04). Antes cada turno
  salía a su hora de inicio con todos los pedidos de la ventana y llegaba a clientes cuyo
  pedido aún no existía. Ahora la unidad sale del almacén cuando ya existen todos los
  pedidos de su ruta, y un pedido posterior solo se agrega si las paradas ya aceptadas
  siguen en plazo. La regla vive en `RelojRuta` (`planificador.comun`) y la usan por igual
  el I-ACO, el AGA-ES-TW, la función objetivo y el ensamblado del plan, de modo que la
  comparación entre los dos algoritmos se mantiene.
- En las simulaciones de 5 días y hasta el colapso, una unidad ya no sale con una ruta
  nueva antes de volver al almacén de la anterior (`UnidadTransporte.ocuparHasta`).
- `ConstructorRutas` acumula el reloj en minutos exactos, como la función objetivo, y solo
  redondea lo que muestra. Antes los redondeos sumados podían correr una entrega un minuto
  más allá del plazo que el algoritmo había evaluado como cumplido; así colapsaba el
  AGA-ES-TW el 12/06/2026 en la simulación hasta el colapso.
- Hora de alimentación: si la unidad espera en el almacén el registro de sus pedidos, el
  conductor come durante la espera sin retrasar entregas; y la ventana (RF-27) se evalúa en
  el turno en que cae la pausa, porque en una ruta que cruza el cambio de turno el conductor
  siguiente toma la unidad en ese punto (Q&A 12).
- Ubicación de los almacenes según la respuesta "CAMBIO" del Q&A: central (27,14),
  Nor-Oeste (12,38) y Este (57,27).

### Added
- Modo oscuro en todo el visualizador: botón sol/luna en la barra lateral y en las
  pantallas de acceso; respeta la preferencia del sistema operativo la primera vez y
  recuerda la elección. Todos los colores salen de los tokens de `tokens.css` (el tema
  oscuro los redefine bajo `[data-tema="oscuro"]`), con contraste de al menos 4.5:1 en
  textos y estados.
- Reinicio de datos antes de un nuevo escenario (RF-50): la Consola de Simulación descarta
  el plan, el reloj, las averías inyectadas y los pedidos registrados, previa confirmación.
- Validación del formulario de averías en los tres escenarios (RF-64): el código de unidad
  debe tener la forma TTNN (TA01, TM03, TB10) y la hora estar entre 0 y 23; si no, se
  indica el error junto al campo y no se permite agregar la avería.
- Uso desde tabletas y celulares (RF-36): bajo 860 px la barra lateral pasa a una barra
  superior compacta que conserva la sesión, el tema y el cierre de sesión, y los
  encabezados envuelven sus acciones en lugar de desbordar.
- Escenario **Día a día** en tiempo real (RF-44): turno vigente según la hora de Lima,
  reloj sincronizado con la hora real y planificación automática del turno siguiente.
- Pedidos registrados por el usuario, uno a uno o desde un archivo con el formato de
  ventas (RF-01, RF-54), con validación de campos obligatorios en el visualizador y en el
  backend (RF-64); los plazos se restringen a 36 h o 4/8/12/18 h (RF-02, RF-03).
- Parámetros de flota y almacenes modificables en caliente por un ADMIN: velocidades,
  capacidades, costos, flota por defecto, umbrales del semáforo y ubicaciones (RF-39,
  RF-56, RF-60, RF-61; Q&A 6, 15 y 16), en `/api/admin/parametros`.
- Hora de alimentación del conductor programada en cada ruta (RF-26, RF-27) sin dejar
  fuera de plazo ninguna entrega; turnos de 5D y colapso limitados a 07:00, 15:00 y 23:00
  (RF-25).
- Marca de pedidos reasignados por avería, resaltados en el mapa y contados en los reportes
  (RF-43, RF-68).
- Reportes en Analytics: tasa de cumplimiento, tiempo real de entrega frente al plazo
  (RF-73), costos por km, por pedido y por tipo de unidad (RF-65), indicadores de
  eficiencia (RF-75), uso de almacenes (RF-71), cuellos de botella (RF-72) y refrigerios
  (RF-74).
- Exportaciones: resultados a Excel/CSV (RF-69), historial de incidencias (RF-67),
  refrigerios, lista de pedidos e itinerario de una unidad en texto (RF-58).
- Filtros de pedidos por plazo y estado (RF-10), filtro por tipo de unidad aplicado al mapa
  (RF-59) y avisos de entregas completadas (RF-09).
- Errores de validación de la API devueltos como 400 con el detalle de cada campo.
- Integración con el retorno de las unidades al almacén (PR #3): la hora de alimentación
  se programa contando el tramo de retorno (se come estacionado en el almacén o antes de
  volver, sin retrasar entregas) y el itinerario y la exportación muestran el almacén de
  retorno.

### Changed
- Centro de Control: la leyenda pasa a un botón desplegable sobre el mapa y los paneles de
  la derecha se organizan en alertas plegables y pestañas Pedidos · Flota · Almacenes, para
  que ninguno quede sin espacio.
- `vite.config.ts` acepta `PAQRAP_BACKEND` para apuntar el proxy a otro backend (por
  defecto `http://localhost:8080`).
- Despliegue en servidor (`deploy/`), válido para la VM de la PUCP y para una instancia EC2 de
  AWS Academy: Docker Compose de producción con
  PostgreSQL persistente, backend con perfil `prod` y proxy inverso Caddy como único punto
  de entrada (80/443, HTTPS opcional con Let's Encrypt), scripts de preparación de la VM,
  despliegue/rollback y respaldo de la base de datos, e imagen de producción del
  visualizador (`frontend/Dockerfile.prod`).
- `spring-boot-starter-actuator` (solo `/actuator/health`) para el healthcheck del backend.
- `.dockerignore` en backend y frontend, y `.gitattributes` para conservar finales de línea LF
  en scripts y Dockerfiles.
- Estructura inicial de carpetas del backend (Spring Boot 3 / Java 21) y del frontend (React + TypeScript + Vite).
- Interfaz `Planificador` y esqueleto de los paquetes `planificador.iaco` y `planificador.agaestw`.
- Configuracion base de Docker Compose para PostgreSQL 16.
- Implementacion completa de los dos algoritmos metaheuristicos sobre el modelo del
  proyecto: `PlanificadorIACO` (Improved Ant Colony Optimization) y
  `PlanificadorAgaEsTw` (Adaptive Genetic Algorithm with Elastic Strategy and Time
  Windows), portados desde los prototipos autonomos de la experimentacion numerica.
- Paquete `planificador.comun` con lo que ambos algoritmos comparten: `Grafo`,
  `ContextoPlanificacion`, `AsignacionUnidad`, `ConstructorRutas`, `EnsambladorPlan`,
  `SelectorAlmacenDespacho`, `EvaluadorCosto` y `RestriccionesPlanificacion`.
- Paquete `experimentacion` que carga un turno de los archivos del cliente con los
  lectores de `carga` y lo resuelve con uno o los dos algoritmos, y su API en
  `/api/experimentacion`.
- El plan viaja al visualizador con el recorrido fechado nodo a nodo, de modo que el
  mapa puede reproducir el movimiento de la flota en tiempo simulado.
- Visualizador construido sobre el documento "STD - Estandares de Interfaz Grafica de
  Usuario": navside, encabezado con reloj dual y controles, mapa de la reticula,
  paneles de seguimiento de pedidos, alertas, flota y almacenes, y las pantallas de
  Consola de Simulacion, Gestion de Pedidos, Analytics y Configuracion.
- Inyeccion de averias desde la Consola de Simulacion, para observar la reasignacion
  de la carga critica de una unidad que queda fuera de servicio.
- Perfil `local` (H2 en memoria, Flyway desactivado) para ejecutar la experimentacion
  numerica y el visualizador sin PostgreSQL.

### Changed
- `application.yml` toma los valores del caso: capacidades de 24, 8 y 4 paquetes,
  velocidades de 40, 25 y 12 km/h, costos de S/ 8,00, S/ 6,00 y S/ 3,00 por kilometro
  y una flota de 10 autos, 15 motos y 12 bicicletas. Antes declaraba valores de
  ejemplo que no correspondian al enunciado.
- `EvaluadorCosto.calcularCostoOperativo` devuelve el costo operativo en soles. Antes
  dividia la distancia entre la velocidad, que es una duracion y no un costo.
- `Grafo` bloquea *tramos* de 1 km y no nodos sueltos: cada lado del poligono abierto
  de un bloqueo se descompone en los tramos que lo componen. Antes un bloqueo cuyos
  vertices distaban varios kilometros no coincidia con ningun tramo recorrido.
- `Ruta` y `PlanRutas` llevan las paradas con sus instantes, el recorrido fechado y
  los indicadores que compara la experimentacion numerica.
- `ParametrosFlota`, `ParametrosAlmacen` y `ParametrosPlanificador` incorporan el
  costo por kilometro, el tamano de la flota, las ubicaciones de los almacenes y los
  parametros de las dos metaheuristicas.
- Surefire ejecuta tambien las clases `*IT`, que hasta ahora se compilaban pero no
  corrian en `mvn test`.

### Fixed
- `LectoresDatosIT` comprueba que los 73 archivos del cliente se leen sin rechazar
  ningun registro, en lugar de limitarse a imprimir un resumen.
