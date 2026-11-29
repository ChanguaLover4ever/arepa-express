# Arepa Express · API Gateway y RabbitMQ en Azure (DOSW Semana 14)

Implementación completa del taller **Arepa Express** con arquitectura de microservicios en **Spring Boot 3.5.16 (Java 21)**, **Azure API Management** como API Gateway y **RabbitMQ 3.13.7** en Azure Container Instances como broker de mensajería.

## Repositorio de los 4 Microservicios

| Microservicio | Rol en la arquitectura | Enlace directo en el repositorio | URL desplegada en Azure Container Apps |
| :--- | :--- | :--- | :--- |
| **`menu-service`** | Catálogo síncrono de arepas (`GET /menu`) | [`menu-service/`](./menu-service/) | `https://menu-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io` |
| **`pedidos-service`** | Recepción hexagonal de pedidos (`POST /pedidos`) + publicador AMQP | [`pedidos-service/`](./pedidos-service/) | `https://pedidos-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io` |
| **`cocina-service`** | Consumidor de cola durable `cocina.pedidos` (`pedido.*`) | [`cocina-service/`](./cocina-service/) | Interno (`arepas-env`, `minReplicas: 1`) |
| **`notificaciones-service`** | Consumidor de cola durable `notificaciones.pedidos` (`pedido.creado`) | [`notificaciones-service/`](./notificaciones-service/) | Interno (`arepas-env`, `minReplicas: 1`) |

## Parámetros del Despliegue

| Parámetro | Valor |
| :--- | :--- |
| **Alias (`NOMBRE`)** | `danieljose` |
| **Región (`LOC`)** | `mexicocentral` (Mexico Central) |
| **Grupo de Recursos (`RG`)** | `rg-arepas-danieljose` |
| **API Gateway (`APIM`)** | `arepas-gw-danieljose` (`https://arepas-gw-danieljose.azure-api.net`) |
| **Broker RabbitMQ** | `arepas-rabbit-danieljose.mexicocentral.azurecontainer.io` (puertos `5672`, `15672`) |
| **Exchange** | `arepas.eventos` (`topic`, `durable: true`) |

## Arquitectura General

```mermaid
flowchart LR
    C["Cliente (curl / Postman)"] -->|HTTPS + Ocp-Apim-Subscription-Key| GW["API Gateway\nAzure API Management\n(arepas-gw-danieljose)"]
    GW -->|"GET /menu-api/menu"| M["menu-service\n(Container Apps)"]
    GW -->|"POST /pedidos-api/pedidos"| P["pedidos-service\n(Container Apps)"]
    P -->|"Publica pedido.creado"| R["RabbitMQ\nExchange: arepas.eventos\n(Azure Container Instances)"]
    R -->|"Binding: pedido.* -> cola cocina.pedidos"| K["cocina-service\n(Container Apps)"]
    R -->|"Binding: pedido.creado -> cola notificaciones.pedidos"| N["notificaciones-service\n(Container Apps)"]
```

---

## Paso 0 · Preparación de Azure

Se creó el grupo de recursos `rg-arepas-danieljose` en la región **`mexicocentral`** (`provisioningState: Succeeded`), se instaló la extensión `containerapp` de Azure CLI y se registraron los proveedores `Microsoft.ContainerInstance`, `Microsoft.OperationalInsights`, `Microsoft.ApiManagement` y `Microsoft.App`.
- Evidencia de consola: [paso-00-preparacion.txt](./docs/evidencias/paso-00-preparacion.txt)

---

## Sección 1 · API Gateway: una sola puerta de entrada

En esta primera sección construimos la base síncrona de **Arepa Express** con Spring Boot (Java 21), contenedores en **Azure Container Apps** y una puerta única de entrada mediante **Azure API Management (APIM)**. El objetivo fue que cada microservicio tuviera una responsabilidad clara y que ningún cliente dependiera de las URLs internas de los contenedores, centralizando en el gateway el enrutamiento, el control de acceso por llave y las transformaciones de respuesta.

### Paso 1 · Creación y prueba local de `menu-service`
Partimos creando [`menu-service/`](./menu-service/) con `spring-boot-starter-web`, fijando `<java.version>21</java.version>` y `<maven.compiler.release>21</maven.compiler.release>` en el `pom.xml` para que el bytecode coincidiera exactamente con la imagen `eclipse-temurin:21-jre` del `Dockerfile` (ya que la máquina local tenía JDK 25). Su controlador `MenuController` expone `GET /menu` devolviendo el catálogo JSON de 3 arepas. Al ejecutarlo localmente en el puerto `8080`, respondió `HTTP/1.1 200` con las tres arepas configuradas.
- Evidencia: [paso-01-menu-local.txt](./docs/evidencias/paso-01-menu-local.txt)

### Paso 2 · Creación de `pedidos-service` (v1) en arquitectura hexagonal
Construimos [`pedidos-service/`](./pedidos-service/) con arquitectura hexagonal desde el inicio para aislar el negocio del protocolo HTTP y dejar listo el terreno para RabbitMQ en la Sección 2:
- **Dominio (`domain`):** `CrearPedidoRequest` y puerto de entrada `CrearPedidoUseCase`.
- **Aplicación (`application`):** `CrearPedidoUseCaseImpl`, encargado de generar el identificador único corto de cada pedido.
- **Infraestructura (`infrastructure`):** controlador REST `PedidoController` (`POST /pedidos`).

Al compilar con Maven (`BUILD SUCCESS`) y probar `POST http://localhost:8080/pedidos` con `{"cliente":"Laura","arepas":["choclo","huevo"]}`, devolvió `HTTP/1.1 201` con `{"estado":"RECIBIDO","pedidoId":"554cd7ba"}`.
- Evidencia: [paso-02-pedidos-local.txt](./docs/evidencias/paso-02-pedidos-local.txt)

### Paso 3 · Despliegue de ambos microservicios en Azure Container Apps
Desplegamos ambos servicios en `rg-arepas-danieljose` (`mexicocentral`) dentro del ambiente `arepas-env` y el registro de imágenes `ca6889f753aaacr.azurecr.io`, exponiendo el puerto `8080`. Como `arepas-env` quedó provisionado en modo *Express* (que no soporta identidad administrada del sistema contra ACR), configuramos credenciales del registro para ambos Container Apps. Ambos arrancaron en estado `Running` respondiendo correctamente:
- `GET https://menu-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io/menu` → `HTTP/1.1 200 OK`
- `POST https://pedidos-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io/pedidos` → `HTTP/1.1 201 Created` (`{"estado":"RECIBIDO","pedidoId":"98af0ad0"}`)
- Evidencia: [paso-03-containerapps-deploy.txt](./docs/evidencias/paso-03-containerapps-deploy.txt)

### Paso 4 · Creación del API Gateway con Azure API Management
Aprovisionamos la instancia **`arepas-gw-danieljose`** en `Mexico Central` con el SKU **`Consumption`**, un modelo *serverless* de pago por llamada ideal para montar un gateway de entrada sin mantener instancias dedicadas costosas. Al finalizar quedó en `provisioningState: Succeeded` bajo `https://arepas-gw-danieljose.azure-api.net`.
- Evidencia: [paso-04-apim-gateway.txt](./docs/evidencias/paso-04-apim-gateway.txt)

### Paso 5 · Publicación de `menu-api` y `pedidos-api` en el gateway
Registramos dentro de APIM las dos APIs públicas apuntando a los FQDNs de Container Apps:
- `menu-api` (`/menu-api` → `menu-service`), operación `GET /menu`.
- `pedidos-api` (`/pedidos-api` → `pedidos-service`), operación `POST /pedidos`.

Ambas se publicaron exclusivamente por `https` y con `subscriptionRequired: true`, desacoplando por completo al cliente de las direcciones reales de los microservicios.
- Evidencia: [paso-05-apim-apis.txt](./docs/evidencias/paso-05-apim-apis.txt)

### Paso 6 · Pruebas del gateway: rechazo `401` sin llave y acceso `200`/`201` con llave
Verificamos el control de acceso en el borde en tres pruebas:
1. **Sin llave (`GET /menu-api/menu`):** el gateway bloqueó la petición directamente con **`HTTP/1.1 401 Access Denied`** sin que el tráfico llegara a `menu-service`.
2. **Con llave (`Ocp-Apim-Subscription-Key` en `GET /menu-api/menu`):** el gateway reenvió la solicitud al backend y respondió **`HTTP/1.1 200 OK`** con las 3 arepas.
3. **Con llave (`POST /pedidos-api/pedidos`):** respondió **`HTTP/1.1 201 Created`** con `{"pedidoId":"2da699e1","estado":"RECIBIDO"}`.

![Captura 401 sin llave en el API Gateway](./docs/capturas/01-gateway-401-sin-llave.png)
- Evidencia textual completa: [paso-06-apim-pruebas.txt](./docs/evidencias/paso-06-apim-pruebas.txt)

### Paso 7 · Política `<outbound>` en `menu-api` (`X-Arepa-Gateway: DOSW Company`)
Aplicamos una política XML en la fase `<outbound>` de `menu-api` con `<set-header name="X-Arepa-Gateway" exists-action="override"><value>DOSW Company</value></set-header>`. Al repetir la consulta `GET /menu-api/menu` con llave de suscripción, la respuesta `HTTP/1.1 200 OK` incluyó el encabezado `X-Arepa-Gateway: DOSW Company` sin haber tocado una sola línea de código de `menu-service`.

![Captura 200 con llave y header X-Arepa-Gateway](./docs/capturas/02-gateway-200-header-politica.png)
- Evidencia textual completa: [paso-07-apim-politica.txt](./docs/evidencias/paso-07-apim-politica.txt)

---

## Sección 2 · Eventos con RabbitMQ: avisar sin esperar

En esta segunda sección convertimos el flujo de pedidos en una arquitectura orientada a eventos. Si `pedidos-service` llamara por HTTP a la cocina y a notificaciones, el cliente tendría que esperar los 3 segundos de preparación y el sistema fallaría si algún consumidor estuviera reiniciándose. Al introducir **RabbitMQ**, `pedidos-service` publica un único evento de dominio y responde de inmediato, mientras cada interesado consume el aviso desde su propia cola durable a su propio ritmo.

### Paso 8 · Levantar RabbitMQ en Azure Container Instances (ACI)
Desplegamos el contenedor `arepas-rabbit` con la imagen `rabbitmq:3-management` (`RabbitMQ 3.13.7` / `Erlang 26.2.5.16`) en `rg-arepas-danieljose` (`mexicocentral`) bajo el FQDN `arepas-rabbit-danieljose.mexicocentral.azurecontainer.io`. Se abrieron los puertos **`5672`** (AMQP para los microservicios) y **`15672`** (Management UI y API HTTP).
- Evidencia: [paso-08-rabbitmq-aci.txt](./docs/evidencias/paso-08-rabbitmq-aci.txt)

### Paso 9 · Verificación inicial del panel de administración de RabbitMQ
Comprobamos el acceso web al panel en `http://arepas-rabbit-danieljose.mexicocentral.azurecontainer.io:15672` (`HTTP/1.1 200 OK`) y la autenticación del usuario administrador `arepas` vía `/api/whoami`. En ese punto inicial el virtual host `/` solo tenía los exchanges internos por defecto (`amq.topic`, `amq.direct`, etc.) y `[]` colas declaradas.
- Evidencia: [paso-09-rabbitmq-panel.txt](./docs/evidencias/paso-09-rabbitmq-panel.txt)

### Paso 10 · `pedidos-service` v2 publica el evento `pedido.creado`
Agregamos `spring-boot-starter-amqp` a [`pedidos-service/`](./pedidos-service/) manteniendo intacta la arquitectura hexagonal:
- **Dominio:** `PedidoCreadoEvent` (`pedidoId`, `cliente`, `arepas`, `fecha`) y el puerto de salida `PedidoEventPublisher`.
- **Aplicación:** `CrearPedidoUseCaseImpl` invoca al puerto de salida tras generar el ID del pedido, sin conocer detalles del broker.
- **Infraestructura:** `RabbitConfig` declara el `TopicExchange` **`arepas.eventos`** con `Jackson2JsonMessageConverter`, y `RabbitPedidoEventPublisherImpl` envía el JSON con `RabbitTemplate.convertAndSend("arepas.eventos", "pedido.creado", evento)`.
- Evidencia: [paso-10-pedidos-eventos.txt](./docs/evidencias/paso-10-pedidos-eventos.txt)

### Paso 11 · Creación de `cocina-service` consumidor de `cocina.pedidos`
Creamos [`cocina-service/`](./cocina-service/) con `spring-boot-starter-web` y `spring-boot-starter-amqp`. En `RabbitConfig` declara la cola durable **`cocina.pedidos`** (`durable = true`) enlazada al exchange `arepas.eventos` mediante el binding **`pedido.*`**, además de un `Jackson2JsonMessageConverter` con `setAlwaysConvertToInferredType(true)` para deserializar directamente al `PedidoCreadoEvent` local sin acoplar nombres de paquetes Java. Su `CocinaListener` simula 3 segundos en la plancha (`Thread.sleep(3000)`) y registra inicio y finalización en logs.
- Evidencia: [paso-11-cocina-service.txt](./docs/evidencias/paso-11-cocina-service.txt)

### Paso 12 · Creación de `notificaciones-service` consumidor de `notificaciones.pedidos`
Creamos [`notificaciones-service/`](./notificaciones-service/) con una estructura equivalente, pero declarando **su propia cola durable** **`notificaciones.pedidos`** unida a `arepas.eventos` con el binding exacto **`pedido.creado`**. Al tener cada servicio su cola independiente conectada al mismo *Topic Exchange*, ambos reciben copia de cada pedido nuevo (patrón *pub/sub* uno a muchos) sin bloquearse entre sí.
- Evidencia: [paso-12-notificaciones-service.txt](./docs/evidencias/paso-12-notificaciones-service.txt)

### Paso 13 · Despliegue en Azure Container Apps y conexión con el broker
Construimos las imágenes en `ca6889f753aaacr.azurecr.io` (`az acr build`) y desplegamos `cocina-service:v1`, `notificaciones-service:v1` y la actualización `pedidos-service:v2` inyectando `RABBIT_HOST`, `RABBIT_USER` y `RABBIT_PASS`. En ambos consumidores fijamos **`--ingress internal`** y **`--min-replicas 1 --max-replicas 1`**: como no reciben peticiones HTTP externas, si escalaran a cero Azure apagaría los contenedores y nadie quedaría escuchando las colas AMQP. Verificamos en RabbitMQ que `cocina.pedidos` y `notificaciones.pedidos` aparecían activas con `consumers: 1` cada una.
- Evidencia: [paso-13-despliegue-broker.txt](./docs/evidencias/paso-13-despliegue-broker.txt)

### Paso 14 · Prueba de punta a punta (E2E) desde el API Gateway
Enviamos el pedido `{"cliente":"Andrés","arepas":["pollo","choclo"]}` por `POST https://arepas-gw-danieljose.azure-api.net/pedidos-api/pedidos` con la llave de suscripción:
- El gateway respondió inmediatamente **`HTTP/1.1 201 Created`** con `{"pedidoId":"31742603","estado":"RECIBIDO"}` *(en un primer intento previo hubo un 502 por cold start desde 0 réplicas de `pedidos-service`, aunque también alcanzó RabbitMQ)*.
- En los logs en vivo de **`notificaciones-service`** (`21:09:00.837Z`) y **`cocina-service`** (`21:09:00.839Z` → `21:09:03.841Z`), ambos servicios procesaron exactamente el mismo `pedidoId` **`31742603`**.

![Captura de logs de cocina y notificaciones procesando el mismo pedido](./docs/capturas/05-logs-cocina-notificaciones.png)

#### Panel de RabbitMQ: Colas, Exchange `arepas.eventos` y Bindings
![Captura del panel de RabbitMQ mostrando las colas](./docs/capturas/03-rabbitmq-colas.png)

![Captura del panel de RabbitMQ mostrando exchange arepas.eventos y sus bindings](./docs/capturas/04-rabbitmq-exchange-bindings.png)

- Evidencia textual completa: [paso-14-prueba-punta-a-punta.txt](./docs/evidencias/paso-14-prueba-punta-a-punta.txt)

---

## Experimentos

Evidencia completa en consola y API de RabbitMQ: [experimentos-rabbitmq.txt](./docs/evidencias/experimentos-rabbitmq.txt)

### Experimento 1 · Uno a muchos (Pub/Sub por Topic Exchange)
- **Comportamiento observado:** Al enviar un único pedido (`31742603`) a `POST /pedidos-api/pedidos`, `pedidos-service` publicó un solo mensaje en `arepas.eventos` con routing key `pedido.creado` (`publish_in: 2` → `publish_out: 4`). El exchange duplicó el evento hacia las dos colas independientes (`cocina.pedidos` con `pedido.*` y `notificaciones.pedidos` con `pedido.creado`), procesándose simultáneamente en `notificaciones-service` (`21:09:00.837Z`) y `cocina-service` (`21:09:00.839Z` → `21:09:03.841Z`).
- **¿Qué pasaría si ambos leyeran de la misma cola?** Actuarían como *competing consumers* (cola de trabajo con reparto *round-robin*): cada evento se entregaría a uno solo de los servicios, dejando pedidos preparados sin notificar o notificados sin preparación.

### Experimento 2 · Cola de trabajo (2 réplicas de `cocina-service` + 6 pedidos)
- Escalado `cocina-service` con `az containerapp update --min-replicas 2 --max-replicas 2`:
  - Réplica 1: `cocina-service--latest-8e58bdb4-b8f4-418b-94ae-110993a672c8` (`Running`)
  - Réplica 2: `cocina-service--latest-87f81e71-4e1c-4cab-af46-294a690a63de` (`Running`)
- Verificado en `/api/queues/%2F/cocina.pedidos`: `"consumers": 2`.
- Al enviar 6 pedidos seguidos por el API Gateway (`a2145859`, `3a2930d5`, `9f006698`, `b80b6bdc`, `4a0be1b2`, `9c260cb8`), RabbitMQ repartió la carga **3 y 3 en paralelo** (tiempo total ~9 s frente a 18 s secuenciales):
  - **Réplica 1 (`8e58bdb4...`):** procesó `3a2930d5`, `b80b6bdc`, `9c260cb8` (`21:19:26.228Z` → `21:19:35.245Z`).
  - **Réplica 2 (`87f81e71...`):** procesó `a2145859`, `9f006698`, `4a0be1b2` (`21:19:26.046Z` → `21:19:35.059Z`).

### Experimento 3 · Los mensajes esperan (`auditoria.pedidos` con `pedido.#` + 3 pedidos)
- Creada la cola durable `auditoria.pedidos` y enlazada a `arepas.eventos` con routing key `pedido.#` (`HTTP/1.1 201 Created`).
- Tras enviar 3 pedidos por el API Gateway (`da17145c`, `af3bd1d8`, `0159663e`), `/api/queues/%2F/auditoria.pedidos` reportó:
  - `"consumers": 0`
  - `"durable": true`
  - `"messages": 3`, `"messages_ready": 3`, `"messages_persistent": 3`
- Los eventos quedaron persistidos esperando a un futuro consumidor sin pérdida de información.
- Bindings activos verificados en `arepas.eventos`: `auditoria.pedidos` (`pedido.#`), `cocina.pedidos` (`pedido.*`) y `notificaciones.pedidos` (`pedido.creado`).

---

## Preguntas de Análisis

1. **¿Qué pasa con los pedidos si `cocina-service` se cae por 5 minutos?**
   Los pedidos no se pierden ni falla el registro para el cliente. Como `pedidos-service` publica en RabbitMQ de forma asíncrona, responde `201 Created` de inmediato y `notificaciones-service` sigue avisando con normalidad. Mientras `cocina-service` está caído, los eventos permanecen almacenados de forma durable en la cola `cocina.pedidos`; al recuperarse, `cocina-service` los consume y procesa en orden.

2. **¿Por qué el gateway devuelve `401` sin que el servicio se entere?**
   Porque Azure API Management actúa como proxy inverso en el borde. Al tener `subscriptionRequired: true`, APIM valida la presencia y validez de la cabecera `Ocp-Apim-Subscription-Key` antes de ejecutar el `<backend><forward-request/>`; si falta la llave, cortocircuita la petición y devuelve `401 Access Denied` sin generar tráfico hacia Container Apps.

3. **¿Dónde validarías el token de un usuario: en el gateway o en cada microservicio?**
   Conviene un enfoque híbrido (defensa en profundidad): validar firma criptográfica, expiración, emisor y audiencia del JWT de forma centralizada en el **API Gateway** (ej. política `validate-jwt`) para frenar peticiones inválidas en el borde, y delegar en cada **microservicio** la **autorización de dominio** (roles, permisos y propiedad del recurso según los *claims* propagados), revalidando internamente en entornos *Zero Trust*.

4. **¿Qué pasa si el pedido se crea pero el evento no se alcanza a publicar?**
   Se produce una inconsistencia de escritura dual (*dual-write*): el cliente recibe confirmación (`201 RECIBIDO`) o el pedido queda guardado, pero la cocina nunca recibe el evento para prepararlo. En producción se mitiga con el patrón **Transactional Outbox** (guardar pedido y evento en la misma transacción local + un *relay* que publica en RabbitMQ con reintentos) junto con consumidores idempotentes.

5. **¿Cuándo usarías una cola y cuándo un tópico en Style Radar?**
   - **Cola (punto a punto / *work queue*):** cuando una tarea pesada debe ser procesada por una única instancia trabajadora repartiendo la carga entre réplicas (ej. procesamiento/clasificación de imágenes de prendas o generación asíncrona de un catálogo).
   - **Tópico (pub/sub por *Topic Exchange*):** cuando un evento de dominio debe desencadenar reacciones independientes en varios servicios a la vez (ej. `prenda.publicada` o `compra.confirmada` consumido simultáneamente por recomendaciones, analítica de tendencias e inventario).

---

## Limpieza de Recursos en Azure

Para evitar consumo de créditos de Azure for Students una vez tomadas las capturas finales, eliminar todo el grupo de recursos:

```bash
az group delete --name rg-arepas-danieljose --yes --no-wait
```
