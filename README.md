# Arepa Express · API Gateway y RabbitMQ en Azure (DOSW Semana 14)

Implementación del taller **Arepa Express** con arquitectura de microservicios en **Spring Boot (Java 21)**, **Azure API Management** como API Gateway y **RabbitMQ** en Azure Container Instances como broker de mensajería.

## Parámetros del Despliegue

| Parámetro | Valor |
| :--- | :--- |
| **Alias (`NOMBRE`)** | `danieljose` |
| **Región (`LOC`)** | `mexicocentral` (Mexico Central) |
| **Grupo de Recursos (`RG`)** | `rg-arepas-danieljose` |
| **API Gateway (`APIM`)** | `arepas-gw-danieljose` (`https://arepas-gw-danieljose.azure-api.net`) |
| **Broker RabbitMQ** | `arepas-rabbit-danieljose.mexicocentral.azurecontainer.io` (puertos `5672`, `15672`) |
| **Exchange** | `arepas.eventos` (`topic`) |

## Arquitectura

```mermaid
flowchart LR
    C["Cliente (curl / Postman)"] -->|HTTPS + Ocp-Apim-Subscription-Key| GW["API Gateway\nAzure API Management\n(arepas-gw-danieljose)"]
    GW -->|"GET /menu-api/menu"| M["menu-service\n(Container Apps)"]
    GW -->|"POST /pedidos-api/pedidos"| P["pedidos-service\n(Container Apps)"]
    P -->|"Publica pedido.creado"| R["RabbitMQ\nExchange: arepas.eventos\n(Azure Container Instances)"]
    R -->|"Binding: pedido.* -> cola cocina.pedidos"| K["cocina-service\n(Container Apps)"]
    R -->|"Binding: pedido.creado -> cola notificaciones.pedidos"| N["notificaciones-service\n(Container Apps)"]
```

## Estructura del Repositorio

```text
arepa-express/
├── menu-service/             # Microservicio de catálogo de arepas (Sección 1)
├── pedidos-service/          # Microservicio hexagonal de pedidos y publicador AMQP (Secciones 1 y 2)
├── cocina-service/           # Consumidor RabbitMQ de cocina (Sección 2)
├── notificaciones-service/   # Consumidor RabbitMQ de notificaciones (Sección 2)
├── docs/evidencias/          # Salidas de consola y evidencias verificables por paso
└── README.md
```

---

## Resumen de Implementación

### Sección 1 · API Gateway (`Azure API Management`)
Se centralizó el acceso externo de **Arepa Express** detrás de **Azure API Management** (`arepas-gw-danieljose`, plan `Consumption` en `Mexico Central`, `https://arepas-gw-danieljose.azure-api.net`):
- **Puerta única y desacoplamiento:** Los clientes únicamente conocen la URL del gateway, el cual enruta `/menu-api/menu` hacia `menu-service` y `/pedidos-api/pedidos` hacia `pedidos-service` en Azure Container Apps (`arepas-env`).
- **Seguridad en el borde (`Ocp-Apim-Subscription-Key`):** Ambas APIs tienen `subscriptionRequired: true`. Las peticiones sin llave son rechazadas en el borde con `HTTP/1.1 401 Access Denied` sin alcanzar los microservicios; al incluir la llave válida, APIM responde `200 OK` y `201 Created`.
- **Políticas declarativas:** Se configuró una política XML `<outbound>` en `menu-api` con `<set-header name="X-Arepa-Gateway" exists-action="override"><value>DOSW Company</value></set-header>`, agregando el encabezado en todas las respuestas de `/menu-api/menu` sin modificar `menu-service`.

### Sección 2 · Eventos Asíncronos con `RabbitMQ`
Se desacopló la recepción de pedidos de su preparación y notificación usando **RabbitMQ 3.13.7** (`rabbitmq:3-management`) en Azure Container Instances (`arepas-rabbit-danieljose.mexicocentral.azurecontainer.io`):
- **Productor hexagonal (`pedidos-service` v2):** Expone el puerto de salida `PedidoEventPublisher`, implementado por `RabbitPedidoEventPublisherImpl`, que serializa `PedidoCreadoEvent` a JSON y lo publica en el `TopicExchange` **`arepas.eventos`** con la routing key **`pedido.creado`**, respondiendo inmediatamente `201 Created` (`RECIBIDO`) sin esperar a los consumidores.
- **Consumidores independientes (1 a N):**
  - `cocina-service` declara la cola durable `cocina.pedidos` con binding `pedido.*` (`minReplicas: 1`), simula 3 s de preparación en plancha y registra el inicio y fin de cada pedido.
  - `notificaciones-service` declara su propia cola durable `notificaciones.pedidos` con binding `pedido.creado` (`minReplicas: 1`) y emite el aviso al cliente en paralelo.

---

## Paso 0 · Preparación de Azure

- **Estado:** Completado
- Grupo de recursos `rg-arepas-danieljose` creado en la región **`mexicocentral`** (`provisioningState: Succeeded`).
- Extensión `containerapp` instalada/actualizada y proveedores `Microsoft.ContainerInstance`, `Microsoft.OperationalInsights`, `Microsoft.ApiManagement` y `Microsoft.App` registrados.
- Evidencia completa: [paso-00-preparacion.txt](./docs/evidencias/paso-00-preparacion.txt)

---

## Sección 1 · API Gateway: una sola puerta de entrada

### Paso 1 · `menu-service`
- **Estado:** Completado
- Proyecto Spring Boot `3.5.16` (Java 21) creado en [`menu-service/`](./menu-service/) con `MenuController` (`GET /menu`), `Dockerfile` (`eclipse-temurin:21-jre`) y `.dockerignore`.
- Compilación `mvn clean package -DskipTests`: `BUILD SUCCESS`.
- Prueba local en `http://localhost:8080/menu` ([paso-01-menu-local.txt](./docs/evidencias/paso-01-menu-local.txt)):

```http
HTTP/1.1 200 
Content-Type: application/json
Transfer-Encoding: chunked
Date: Sun, 29 Nov 2026 19:26:00 GMT

[{"id":1,"nombre":"Arepa de choclo con queso","precio":9000},{"id":2,"nombre":"Arepa rellena de pollo","precio":11000},{"id":3,"nombre":"Arepa de huevo","precio":7000}]
```

### Paso 2 · `pedidos-service` (versión 1)
- **Estado:** Completado
- Proyecto Maven Spring Boot `3.5.16` (Java 21) creado con arquitectura hexagonal en [`pedidos-service/`](./pedidos-service/):
  - `domain/model/CrearPedidoRequest.java`
  - `domain/port/in/CrearPedidoUseCase.java`
  - `application/usecase/CrearPedidoUseCaseImpl.java`
  - `infrastructure/adapter/in/rest/PedidoController.java` (`POST /pedidos`)
  - `Dockerfile` (`eclipse-temurin:21-jre`) y `.dockerignore`
- Compilación `mvn clean package -DskipTests`: `BUILD SUCCESS`.
- Prueba local `POST http://localhost:8080/pedidos` ([paso-02-pedidos-local.txt](./docs/evidencias/paso-02-pedidos-local.txt)):

```http
HTTP/1.1 201 
Content-Type: application/json
Transfer-Encoding: chunked
Date: Sun, 29 Nov 2026 19:44:35 GMT

{"estado":"RECIBIDO","pedidoId":"554cd7ba"}
```

### Paso 3 · Despliegue en Azure Container Apps
- **Estado:** Completado
- Ambiente `arepas-env` y registro `ca6889f753aaacr.azurecr.io` creados en `rg-arepas-danieljose` (`mexicocentral`).
- Servicios desplegados y en ejecución (`provisioningState: Succeeded`, `runningStatus: Running`):
  - `MENU_URL`: `https://menu-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io`
  - `PEDIDOS_URL`: `https://pedidos-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io`
- Verificación HTTP directa ([paso-03-containerapps-deploy.txt](./docs/evidencias/paso-03-containerapps-deploy.txt)):
  - `GET https://menu-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io/menu` -> `HTTP/1.1 200 OK`
  - `POST https://pedidos-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io/pedidos` -> `HTTP/1.1 201 Created` (`{"estado":"RECIBIDO","pedidoId":"98af0ad0"}`)

### Paso 4 · Creación del API Gateway (Azure API Management)
- **Estado:** Completado
- Instancia de Azure API Management `arepas-gw-danieljose` creada en `rg-arepas-danieljose` (`Mexico Central`) con SKU **`Consumption`**.
- Gateway URL: `https://arepas-gw-danieljose.azure-api.net` (`provisioningState: Succeeded`).
- Evidencia completa: [paso-04-apim-gateway.txt](./docs/evidencias/paso-04-apim-gateway.txt)

```json
{
  "gatewayUrl": "https://arepas-gw-danieljose.azure-api.net",
  "location": "Mexico Central",
  "name": "arepas-gw-danieljose",
  "provisioningState": "Succeeded",
  "sku": "Consumption"
}
```

### Paso 5 · Publicación de APIs en el Gateway
- **Estado:** Completado
- Publicadas las dos APIs y sus operaciones en `arepas-gw-danieljose` con llave de suscripción obligatoria (`subscriptionRequired: true`, header `Ocp-Apim-Subscription-Key`):
  - `menu-api` (`/menu-api` -> `https://menu-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io`), operación `GET /menu`.
  - `pedidos-api` (`/pedidos-api` -> `https://pedidos-service.blueforest-f2a9c971.mexicocentral.azurecontainerapps.io`), operación `POST /pedidos`.
- Evidencia completa: [paso-05-apim-apis.txt](./docs/evidencias/paso-05-apim-apis.txt)

### Paso 6 · Pruebas del Gateway (401 sin llave / 200 con llave)
- **Estado:** Completado
- **Sin llave (`GET /menu-api/menu`):** El gateway rechazó la petición antes de alcanzar el backend:
  ```http
  HTTP/1.1 401 Access Denied
  { "statusCode": 401, "message": "Access denied due to missing subscription key. Make sure to include subscription key when making requests to an API." }
  ```
- **Con llave (`Ocp-Apim-Subscription-Key`):**
  - `GET https://arepas-gw-danieljose.azure-api.net/menu-api/menu` -> `HTTP/1.1 200 OK`
  - `POST https://arepas-gw-danieljose.azure-api.net/pedidos-api/pedidos` -> `HTTP/1.1 201 Created` (`{"pedidoId":"2da699e1","estado":"RECIBIDO"}`)
- Evidencia completa: [paso-06-apim-pruebas.txt](./docs/evidencias/paso-06-apim-pruebas.txt)

### Paso 7 · Política Outbound (`X-Arepa-Gateway`)
- **Estado:** Completado
- Aplicada política XML `<outbound>` en `menu-api` dentro de `arepas-gw-danieljose` para firmar cada respuesta con el header `X-Arepa-Gateway: DOSW Company` sin modificar `menu-service`.
- Prueba `GET https://arepas-gw-danieljose.azure-api.net/menu-api/menu` con llave ([paso-07-apim-politica.txt](./docs/evidencias/paso-07-apim-politica.txt)):

```http
HTTP/1.1 200 OK
Content-Type: application/json
Date: Sun, 29 Nov 2026 21:07:59 GMT
Cache-Control: private
Transfer-Encoding: chunked
X-Arepa-Gateway: DOSW Company

[{"id":1,"nombre":"Arepa de choclo con queso","precio":9000},{"id":2,"nombre":"Arepa rellena de pollo","precio":11000},{"id":3,"nombre":"Arepa de huevo","precio":7000}]
```

---

## Sección 2 · Eventos con RabbitMQ: avisar sin esperar

### Paso 8 · Levantar RabbitMQ en Azure Container Instances
- **Estado:** Completado
- Contenedor `arepas-rabbit` (`rabbitmq:3-management`) desplegado en `rg-arepas-danieljose` (`mexicocentral`), estado `Running`, IP pública `172.195.75.63`, FQDN `arepas-rabbit-danieljose.mexicocentral.azurecontainer.io` y puertos `5672` / `15672`.
- Verificación de la API de administración (`GET /api/overview` en puerto `15672`): `HTTP/1.1 200 OK` (`RabbitMQ 3.13.7`).
- Evidencia completa: [paso-08-rabbitmq-aci.txt](./docs/evidencias/paso-08-rabbitmq-aci.txt)

```json
{
  "fqdn": "arepas-rabbit-danieljose.mexicocentral.azurecontainer.io",
  "instanceState": "Running",
  "ip": "172.195.75.63",
  "location": "mexicocentral",
  "name": "arepas-rabbit",
  "ports": [
    { "port": 5672, "protocol": "TCP" },
    { "port": 15672, "protocol": "TCP" }
  ],
  "provisioningState": "Succeeded"
}
```

### Paso 9 · Panel de administración de RabbitMQ
- **Estado:** Completado
- Panel web verificado en `http://arepas-rabbit-danieljose.mexicocentral.azurecontainer.io:15672` (`HTTP/1.1 200 OK`, `<title>RabbitMQ Management</title>`).
- Autenticación verificada en `/api/whoami`: usuario `arepas` con rol `administrator`.
- Estado inicial del vhost `/`: exchanges por defecto presentes (`amq.direct`, `amq.fanout`, `amq.headers`, `amq.match`, `amq.topic`, `amq.rabbitmq.trace`) y `[]` colas en `/api/queues` antes de desplegar productores y consumidores.
- Evidencia completa: [paso-09-rabbitmq-panel.txt](./docs/evidencias/paso-09-rabbitmq-panel.txt)

### Paso 10 · `pedidos-service` publica evento `pedido.creado`
- **Estado:** Completado
- Actualizado [`pedidos-service/`](./pedidos-service/) a versión 2 hexagonal con `spring-boot-starter-amqp`:
  - Evento de dominio: `domain/model/PedidoCreadoEvent.java`
  - Puerto de salida: `domain/port/out/PedidoEventPublisher.java`
  - Configuración AMQP: `infrastructure/config/RabbitConfig.java` (`TopicExchange("arepas.eventos")` + `Jackson2JsonMessageConverter`)
  - Adaptador de salida: `infrastructure/adapter/out/messaging/RabbitPedidoEventPublisherImpl.java` (routing key `pedido.creado`)
  - Caso de uso v2: `application/usecase/CrearPedidoUseCaseImpl.java`
- Compilación `mvn clean package -DskipTests`: `BUILD SUCCESS`.
- Evidencia completa: [paso-10-pedidos-eventos.txt](./docs/evidencias/paso-10-pedidos-eventos.txt)

### Paso 11 · `cocina-service` consume de `cocina.pedidos`
- **Estado:** Completado
- Proyecto Spring Boot `3.5.16` (Java 21) creado en [`cocina-service/`](./cocina-service/) con `spring-boot-starter-web` y `spring-boot-starter-amqp`:
  - Exchange `TopicExchange("arepas.eventos")`
  - Cola durable `cocina.pedidos` (`durable = true`)
  - Binding `pedido.*` sobre `arepas.eventos`
  - `Jackson2JsonMessageConverter` (`setAlwaysConvertToInferredType(true)`)
  - Consumidor `CocinaListener` con `@RabbitListener(queues = "cocina.pedidos")`
- Compilación `mvn clean package -DskipTests`: `BUILD SUCCESS`.
- Evidencia completa: [paso-11-cocina-service.txt](./docs/evidencias/paso-11-cocina-service.txt)

### Paso 12 · `notificaciones-service` consume de `notificaciones.pedidos`
- **Estado:** Completado
- Proyecto Spring Boot `3.5.16` (Java 21) creado en [`notificaciones-service/`](./notificaciones-service/) con `spring-boot-starter-web` y `spring-boot-starter-amqp`:
  - Exchange `TopicExchange("arepas.eventos")`
  - Cola durable `notificaciones.pedidos` (`durable = true`)
  - Binding `pedido.creado` sobre `arepas.eventos`
  - `Jackson2JsonMessageConverter` (`setAlwaysConvertToInferredType(true)`)
  - Consumidor `NotificacionesListener` con `@RabbitListener(queues = "notificaciones.pedidos")`
- Compilación `mvn clean package -DskipTests`: `BUILD SUCCESS`.
- Evidencia completa: [paso-12-notificaciones-service.txt](./docs/evidencias/paso-12-notificaciones-service.txt)

### Paso 13 · Despliegue y conexión con el broker
- **Estado:** Completado
- Desplegados en Azure Container Apps (`arepas-env`) y conectados a `arepas-rabbit-danieljose.mexicocentral.azurecontainer.io:5672`:
  - `cocina-service` (`ca6889f753aaacr.azurecr.io/cocina-service:v1`, ingress `internal`, `minReplicas: 1`, `maxReplicas: 1`, estado `Running`)
  - `notificaciones-service` (`ca6889f753aaacr.azurecr.io/notificaciones-service:v1`, ingress `internal`, `minReplicas: 1`, `maxReplicas: 1`, estado `Running`)
  - `pedidos-service` actualizado a `ca6889f753aaacr.azurecr.io/pedidos-service:v2` (ingress `external`, estado `Running`)
- Verificación en RabbitMQ (`/api/queues` y bindings de `arepas.eventos`):
  - Cola durable `cocina.pedidos` (`consumers: 1`, binding `pedido.*`)
  - Cola durable `notificaciones.pedidos` (`consumers: 1`, binding `pedido.creado`)
- Evidencia completa: [paso-13-despliegue-broker.txt](./docs/evidencias/paso-13-despliegue-broker.txt)

### Paso 14 · Prueba de punta a punta
- **Estado:** Completado
- Pedido enviado a través del API Gateway (`POST https://arepas-gw-danieljose.azure-api.net/pedidos-api/pedidos`) con body `{"cliente":"Andrés","arepas":["pollo","choclo"]}`:
  ```http
  HTTP/1.1 201 Created
  Content-Type: application/json
  Date: Sun, 29 Nov 2026 21:09:00 GMT
  Cache-Control: private
  Transfer-Encoding: chunked

  {"pedidoId":"31742603","estado":"RECIBIDO"}
  ```
- Logs en vivo verificando el procesamiento asíncrono del mismo `pedidoId` (`31742603`) en ambos consumidores:
  - **`cocina-service`:**
    ```text
    2026-11-29T21:09:00.839Z  INFO ... CocinaListener : 🔥 Preparando [pollo, choclo] para Andrés (pedido 31742603)
    2026-11-29T21:09:03.841Z  INFO ... CocinaListener : ✅ Pedido 31742603 listo
    ```
  - **`notificaciones-service`:**
    ```text
    2026-11-29T21:09:00.837Z  INFO ... NotificacionesListener : 📲 Hola Andrés, recibimos tu pedido 31742603. ¡Ya lo estamos preparando!
    ```
- Estadísticas verificadas en RabbitMQ: `arepas.eventos` (`publish_in: 2`, `publish_out: 4`), `cocina.pedidos` (`publish: 2`, `deliver: 2`, `ack: 2`) y `notificaciones.pedidos` (`publish: 2`, `deliver: 2`, `ack: 2`).
- Evidencia completa: [paso-14-prueba-punta-a-punta.txt](./docs/evidencias/paso-14-prueba-punta-a-punta.txt)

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
