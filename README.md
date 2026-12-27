# TumiPay: pay-ins en stablecoins

Microservicio que permite a los comercios cobrar en stablecoins (USDC y USDT sobre Ethereum y Polygon) y les acredita cada pago una sola vez en un ledger de partida doble.

Es la solución a la prueba técnica IT-TEST-004. La custodia está simulada, todos los datos son sintéticos y no se mueven fondos reales; no es un servicio de pagos listo para producción (ver [Consideraciones para producción](#consideraciones-para-producción)).

**Contenido:** [Visión general](#1-visión-general) · [Arquitectura](#2-arquitectura) · [Puesta en marcha](#3-puesta-en-marcha) · [Flujos de negocio](#4-flujos-de-negocio) · [Base de datos](#5-base-de-datos) · [API](#6-api) · [Pruebas y calidad](#7-pruebas-y-calidad) · [Decisiones y alcance](#8-decisiones-alcance-y-consideraciones)

---

## 1. Visión general

**Qué es un pay-in en stablecoins.** Una stablecoin es un token cuyo valor sigue al de una moneda fiduciaria: 1 USDC equivale a 1 dólar. Un pay-in es una orden de cobro: el comercio espera recibir, por ejemplo, 100 USDC en Ethereum. El servicio le asigna al pagador una dirección de depósito y espera a que la transferencia aparezca en la blockchain. Cada bloque nuevo suma una *confirmación*. Cuando hay suficientes (12 en Ethereum), el pago se considera firme y se acredita al comercio. Aun así, la red puede *reorganizarse* y anular una transferencia que ya parecía confirmada.

**El problema.** El proveedor de custodia informa de la transferencia varias veces, a veces desordenada y con confirmaciones crecientes. El comercio debe recibir el abono exactamente una vez, nunca por un pago incorrecto, tardío o revertido, y todo saldo debe poder explicarse.

**Qué hace el servicio** con esa orden de 100 USDC:
1. Guarda la orden y pide una dirección de depósito al proveedor de custodia.
2. Recibe los eventos firmados del proveedor y sigue la transferencia hasta las 12 confirmaciones.
3. Liquida el pago en el ledger: el saldo del comercio sube 100 USDC.
4. Si la transferencia se revierte por una reorganización, registra un asiento de reverso exacto.
5. Notifica al comercio cada cambio de estado mediante webhooks firmados.

| Actor | Cómo interactúa |
|---|---|
| Comercio | Crea y consulta pay-ins y saldos por la API REST; recibe webhooks firmados |
| Pagador | Envía los tokens a la dirección de depósito; nunca llama al servicio |
| Proveedor de custodia (simulado) | Asigna direcciones de depósito y envía eventos de transferencia firmados |
| Operador | Revisa órdenes retenidas y reactiva trabajo agotado con funciones de base de datos auditadas |

**Garantías.** Hay que distinguir el efecto financiero de la entrega de mensajes:

| Efecto | Garantía |
|---|---|
| Liquidación y reverso en el ledger | Exactamente una vez por orden y por transferencia, protegido por la aplicación y por restricciones únicas de PostgreSQL |
| Eventos del proveedor | Pueden llegar repetidos o desordenados; cada uno se procesa con efecto único |
| Creación por HTTP | Reintentar con el mismo `Idempotency-Key` devuelve la misma respuesta; no crea otra orden |
| Webhooks al comercio | Al menos una vez y en orden por pedido; el comercio debe deduplicar |

---

## 2. Arquitectura

### Contexto
```mermaid
flowchart LR
  merchant["Sistema del comercio"]
  payer["Wallet del pagador"]
  chain[("Blockchain")]
  custody["Proveedor de custodia<br/>(simulado)"]
  operator["Operador"]
  subgraph service["Servicio de pay-ins"]
    api["API REST"]
    workers["Workers en segundo plano"]
    db[("PostgreSQL")]
  end
  merchant -- "crea y consulta pay-ins y saldos" --> api
  api -- "pide dirección de depósito" --> custody
  payer -- "transferencia de tokens" --> chain
  chain -. "observada por" .-> custody
  custody -- "eventos firmados" --> api
  workers -- "webhooks firmados" --> merchant
  api --> db
  workers --> db
  operator -- "redrive y métricas" --> db
```

### Componentes
El código sigue la arquitectura hexagonal generada con el scaffold de Bancolombia: el dominio define puertos, los adaptadores los implementan y las dependencias apuntan siempre hacia el dominio. `validateStructure` y pruebas ArchUnit lo hacen cumplir.

```mermaid
flowchart TB
  subgraph sync["Síncrono: petición HTTP"]
    rest["api-rest<br/>controladores, validación, firma HMAC"]
  end
  subgraph async["Asíncrono: workers programados"]
    jobs["app-service<br/>recuperación de direcciones, expiración,<br/>procesamiento de eventos, envío de webhooks"]
  end
  subgraph core["Dominio"]
    usecase["usecase<br/>un caso de uso por operación"]
    model["model<br/>PayIn, OnChainTransfer, JournalEntry,<br/>MerchantBalance, puertos"]
  end
  subgraph adapters["Adaptadores de salida"]
    persistence["persistence<br/>JPA y SQL nativo"]
    simulator["custody-simulator"]
    notifier["merchant-notification<br/>webhooks firmados"]
  end
  rest --> usecase
  jobs --> usecase
  usecase --> model
  persistence -. implementa puertos .-> model
  simulator -.-> model
  notifier -.-> model
  persistence --> pg[("PostgreSQL")]
```

| Componente | Responsabilidad |
|---|---|
| `model` | Reglas de negocio sin frameworks: transiciones de estado, observación de transferencias, partida doble, aritmética exacta de saldos y los puertos |
| `usecase` | Orquesta una operación a través de los puertos; la hora llega de un `Clock` inyectado |
| `api-rest` | Endpoints Spring MVC, validación, verificación de la firma de custodia y sobre de respuesta |
| `persistence` | Transacciones, bloqueos de filas, reclamo de trabajo y todo el SQL; migraciones Flyway |
| `custody-simulator` | `CustodyProvider` determinista con modos de éxito y de fallo |
| `merchant-notification` | Firma y envía webhooks HTTPS, solo hacia direcciones IP públicas |
| `app-service` | Aplicación Spring Boot: cableado por constructor, configuración y workers |

**Qué ocurre en la petición y qué en segundo plano.** La creación de un pay-in es síncrona: guarda la orden, llama al proveedor de custodia y responde con la dirección. La llamada al proveedor ocurre fuera de cualquier transacción, y si falla un worker la reintenta. La recepción de eventos de custodia solo valida y guarda. Todo lo que depende de la blockchain (procesar eventos, liquidar, revertir), la expiración y el envío de webhooks lo hacen workers que consultan PostgreSQL. Ninguna transacción de base de datos abarca una llamada externa.

### Patrones de diseño aplicados
| Patrón | Dónde se aplica |
|---|---|
| Puertos y adaptadores (hexagonal) | Puertos en `model/*/gateways`; adaptadores en `infrastructure` |
| Agregado, objetos de valor y máquina de estados (DDD) | `PayIn` decide cada transición; `PayInState` define las permitidas |
| Caso de uso | Una clase por operación en `usecase` |
| Idempotency key | `api_idempotency` guarda la huella de la petición y la respuesta exacta |
| Transactional inbox y outbox | `custody_event` y `outbox_notification`, en la misma transacción que el cambio de estado |
| Lease con fencing token | Reclamo de trabajo por los workers con `FOR UPDATE SKIP LOCKED` |
| Partida doble con asiento compensatorio | `journal_entry` y `ledger_posting`; las correcciones son asientos nuevos |
| Reintento con backoff exponencial | Asignación de direcciones, eventos y webhooks (estos últimos con jitter) |
| Adaptador simulado | `custody-simulator` implementa el mismo puerto que un proveedor real |

### Stack tecnológico
| Área | Elección |
|---|---|
| Lenguaje | Java 21, Gradle Wrapper 8.14.3 |
| Framework | Spring Boot 3.5.16 (MVC, Data JPA, scheduling, Actuator) |
| Scaffold | Plugin de arquitectura limpia de Bancolombia 3.27.0 |
| Base de datos | PostgreSQL 17, Flyway 11.7.2 |
| HTTP saliente | Spring `RestClient` sobre Apache HttpClient 5.6 |
| Pruebas | JUnit 5, Mockito, AssertJ, ArchUnit, Testcontainers, JaCoCo |
| Calidad | Checkstyle, google-java-format (Spotless), bloqueo de dependencias |
| Contratos | OpenAPI 3.0.3 (lint con Redocly), OpenSpec 2.4.1 |
| Entrega | Docker Compose, colecciones Postman (manual y E2E) con Newman |

### Estructura del proyecto
```text
applications/app-service/                 aplicación Spring Boot: config/, scheduler/, adapter/
domain/model/                             agregados, objetos de valor, puertos (*/gateways)
domain/usecase/                           un paquete por operación
infrastructure/entry-points/api-rest/     controller/ request/ response/ mapper/ security/ ...
infrastructure/driven-adapters/
  persistence/                            adapter/ repository/ entity/ ...; db/migration V1-V7
  custody-simulator/                      proveedor de custodia determinista
  merchant-notification/                  envío de webhooks
deployment/                               Dockerfiles, roles de base de datos, receptor de demo
api/openapi.yaml                          contrato HTTP
openspec/changes/stablecoin-payins/       especificación funcional
postman/                                  colecciones manual y E2E, entorno sintético y script de Newman
```

---

## 3. Puesta en marcha

**Requisitos:** JDK 21, Docker con Compose v2, Node.js 22.20 o superior (solo para Newman y las herramientas de contratos), `curl` y `openssl`.

**1. Configurar.** Copia la plantilla; nunca subas `.env` al repositorio.
```bash
cp .env.example .env
```

| Variable | Valor |
|---|---|
| `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_MIGRATION_USERNAME` | Deja los valores de la plantilla |
| `DATABASE_ADMIN_PASSWORD`, `DATABASE_MIGRATION_PASSWORD`, `DATABASE_PASSWORD` | Tres contraseñas aleatorias distintas |
| `CUSTODY_WEBHOOK_SECRET` | Al menos 32 bytes aleatorios; lo comparte el proveedor de custodia |
| `TUMIPAY_MERCHANT_DEMO_WEBHOOK_SECRET` | Al menos 32 bytes aleatorios; clave con la que se firman los webhooks del comercio de demo |
| `WEBHOOK_ALLOWED_HOSTS` | Hosts exactos aceptados en `webhook_url`, separados por comas, por ejemplo `merchant.example.com` |
| `CUSTODY_SIMULATOR_MODE` | `SUCCESS` (por defecto), `TEMPORARY_FAILURE`, `PERMANENT_FAILURE` o `MIXED`. `MIXED` es para demos: cerca del 80 % de los pay-ins recibe dirección, el 10 % falla una vez y se recupera, y el 10 % falla definitivamente. Newman requiere `SUCCESS` |
| `NOTIFICATION_EGRESS_MODE`, `MERCHANT_RECEIVER_URL` | `PUBLIC` para comercios HTTPS reales; para la demo local, `SIMULATION` y `http://merchant-receiver:8090/notifications` |

`openssl rand -base64 48` genera una contraseña o un secreto adecuados. Las contraseñas de base de datos solo se aplican al crear el volumen por primera vez.

**2. Compilar y arrancar.**
```bash
./gradlew :app-service:bootJar
docker compose --profile simulation up --build -d   # app, PostgreSQL, migración y receptor de demo
curl -s http://localhost:8081/actuator/health       # {"status":"UP",...}
```
Sin `--profile simulation` no arranca el receptor de demo. Un contenedor de un solo uso aplica las migraciones Flyway con el rol propietario antes de que arranque la aplicación.

| Servicio | Dirección | Variable para cambiar el puerto |
|---|---|---|
| API de negocio | `127.0.0.1:8080` | `HTTP_PORT` |
| Salud y métricas | `127.0.0.1:8081` | `MANAGEMENT_HTTP_PORT` |
| PostgreSQL | `127.0.0.1:5432` | `DATABASE_PORT` |
| Receptor de demo del comercio | `127.0.0.1:8090` | `RECEIVER_PORT` |

El receptor de demo verifica firmas, deduplica notificaciones y las lista en `GET /notifications`. Con `POST /control/failures?count=N&status=CODE` hace fallar las siguientes entregas.

**3. Operar.**
```bash
docker compose logs -f application                   # logs JSON con correlation_id, pay_in_id, receipt_id y tx_hash
docker compose exec postgres psql -U tumipay_migration -d tumipay
docker compose down                                  # conserva el volumen de datos
```
Los contenedores se ejecutan sin root, con el sistema de archivos en solo lectura, sin capacidades de Linux y con imágenes fijadas por digest.

---

## 4. Flujos de negocio

Todos los ejemplos siguen la misma orden: **100 USDC en Ethereum**, es decir, `100000000` unidades mínimas con 6 decimales y un umbral de 12 confirmaciones.

### Ciclo de vida
```mermaid
stateDiagram-v2
  [*] --> CREATED: orden guardada
  CREATED --> AWAITING_PAYMENT: dirección asignada
  CREATED --> EXPIRED: vence antes de asignar
  CREATED --> FAILED: custodia rechaza definitivamente
  AWAITING_PAYMENT --> DETECTED: transferencia bajo el umbral
  AWAITING_PAYMENT --> CONFIRMED: transferencia en el umbral
  AWAITING_PAYMENT --> EXPIRED: vence sin pago
  DETECTED --> CONFIRMED: alcanza el umbral
  CONFIRMED --> SETTLED: asiento registrado
  DETECTED --> AWAITING_PAYMENT: reorg sin abono
  CONFIRMED --> AWAITING_PAYMENT: reorg sin abono
  EXPIRED --> AWAITING_PAYMENT: reorg sin abono, vuelve a EXPIRED
  EXPIRED --> DETECTED: llega tarde un pago hecho a tiempo
  EXPIRED --> CONFIRMED: llega tarde un pago hecho a tiempo
  SETTLED --> ON_HOLD: reverso por reorg o anomalía
  AWAITING_PAYMENT --> ON_HOLD: anomalía
  DETECTED --> ON_HOLD: anomalía
  CONFIRMED --> ON_HOLD: anomalía
  EXPIRED --> ON_HOLD: pago tardío o anómalo
  FAILED --> ON_HOLD: pago a una orden fallida
  ON_HOLD --> AWAITING_PAYMENT: reorg sin abono, vuelve a ON_HOLD
```
- **Transiciones válidas.** El diagrama muestra las transiciones que usan los flujos; `PayIn` rechaza cualquier otra y no se guarda nada parcial. El dominio también admite pasar a `FAILED` ante un fallo irrecuperable demostrado, pero los flujos actuales solo lo usan cuando la custodia rechaza la dirección.
- **Pasos transitorios.** Las flechas que vuelven a `EXPIRED` u `ON_HOLD` son pasos transitorios que quedan en el historial: el estado final se decide en la misma transacción.
- **`ON_HOLD`.** Una orden en `ON_HOLD` no sale de ese estado por sí sola y conserva todos sus motivos. El servicio no ofrece ningún mecanismo para resolverla (ni devolución ni liberación): queda para revisión fuera del sistema (ver [Consideraciones para producción](#consideraciones-para-producción)).

### 4.1 Creación del pay-in y asignación de la dirección
**Disparador:** `POST /api/v1/pay-ins` con la cabecera `Idempotency-Key`.

```mermaid
sequenceDiagram
  participant M as Comercio
  participant S as Servicio
  participant DB as PostgreSQL
  participant C as Proveedor de custodia
  M->>S: POST /api/v1/pay-ins (Idempotency-Key)
  S->>DB: ¿clave ya usada? devuelve la respuesta guardada
  S->>DB: tx 1: orden CREATED, pagador, historial, notificación, trabajo de asignación
  S->>DB: tx 2: reclama el trabajo (lease, fencing token)
  S->>C: pide la dirección (sin transacción abierta)
  C-->>S: dirección
  S->>DB: tx 3: vincula la dirección, AWAITING_PAYMENT, historial, notificación, respuesta
  S-->>M: 201 con dirección, umbral y expiración
```

1. **Validación.** Se valida la petición: monto, activo y red, país ISO, correo, direcciones EVM y una `webhook_url` HTTPS cuyo host esté permitido.
2. **Idempotencia.** Si el comercio ya usó la clave, el servicio responde según el caso:
   - misma petición: la respuesta guardada, byte a byte;
   - otra petición con la misma clave: `409` código `103`;
   - el primer intento sigue en curso: `409` código `105`;
   - otra clave para un `client_order_id` existente: `409` código `104`.
3. **Orden antes que custodia.** La orden se guarda antes de llamar a la custodia, así que una caída no la pierde.
4. **Asignación.** `CreatePayInUseCase` invoca `AllocateDepositAddressUseCase`, que llama al `CustodyProvider` dentro de la propia petición pero fuera de toda transacción. Después vincula la dirección de forma permanente: una dirección nunca se reutiliza.
5. **Resultado:**
   - éxito: `201` en `AWAITING_PAYMENT` con la dirección;
   - custodia no disponible temporalmente: `503` código `109` con `Retry-After`, y un worker reintenta cada 5 s con backoff, hasta 8 intentos;
   - rechazo definitivo: la orden pasa a `FAILED` y se responde `502` código `110`.

Ejemplo con el comercio de demo; la respuesta trae `pay_in_id` y `deposit_address`:
```bash
curl -s -X POST http://localhost:8080/api/v1/pay-ins \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: readme-001' \
  -d '{"merchant_id":"11111111-1111-4111-8111-111111111111","client_order_id":"readme-001","expected_amount":"100000000","asset_code":"USDC","network_code":"ETHEREUM","country_code":"CO","webhook_url":"https://merchant.example.com/tumipay/events","payer":{"document_type":"SYNTHETIC","document_number":"TEST-0001","full_name":"Synthetic Payer","email":"payer@example.com"}}'
```

**Expiración.** Un worker revisa cada 5 s las órdenes que pasaron `expires_at` sin un pago elegible y las marca `EXPIRED`. Por defecto vencen a los 30 minutos; se admite de 1 a 1440.

### 4.2 Recepción de eventos de custodia
**Disparador:** el proveedor envía `TRANSFER_DETECTED`, `CONFIRMATIONS_UPDATED` o `TRANSFER_REORGED` a `POST /api/v1/custody/events`.

1. **Firma.** La firma `X-Custody-Signature: sha256=<hex>` se verifica sobre los bytes exactos (máximo 32768) con comparación en tiempo constante, antes de interpretar el JSON. Si falla: `401` código `107`.
2. **Validación.** Se validan los campos y se rechazan eventos fechados más de 60 s en el futuro.
3. **Inbox.** `IngestCustodyEventUseCase` guarda los bytes exactos como recibo `custody_event` (inbox transaccional) y responde `202` con un `receipt_id`. Nada más ocurre durante la petición.
4. **Duplicados.**
   - Un reenvío idéntico devuelve el recibo original.
   - El mismo `event_id` con otros bytes responde `409` código `108`, queda registrado como conflicto y retiene la orden.

Ejemplo, tras cargar el entorno con `set -a; . ./.env; set +a` y usando tu propia dirección y fechas:
```bash
BODY='{"event_id":"evt-1","event_type":"TRANSFER_DETECTED","network_code":"ETHEREUM","tx_hash":"0x23d2c167f6a53ad9dfb9613009a6f145a38f87526c0f169de19b352190f87be4","log_index":0,"from_address":"0x1111111111111111111111111111111111111111","to_address":"<deposit_address>","asset_code":"USDC","token_contract":"0x0000000000000000000000000000000000000001","amount":"100000000","block_number":"100","confirmations":2,"occurred_at":"<posterior a created_at>","event_at":"<no futura>"}'
SIG=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac "$CUSTODY_WEBHOOK_SECRET" -hex | sed 's/^.* //')
curl -s -X POST http://localhost:8080/api/v1/custody/events \
  -H 'Content-Type: application/json' -H "X-Custody-Signature: sha256=$SIG" --data-binary "$BODY"
```

### 4.3 Detección, confirmaciones y liquidación
**Disparador:** el worker de eventos, cada segundo.

```mermaid
sequenceDiagram
  participant W as Worker de eventos
  participant DB as PostgreSQL
  W->>DB: reclama hasta 20 recibos pendientes (SKIP LOCKED, lease)
  loop cada recibo, en una transacción
    W->>DB: bloquea transferencia, dirección, orden y recibo
    W->>W: aplica la observación a la transferencia y a la orden
    alt 12 confirmaciones y nada pendiente
      W->>DB: asiento y 2 apuntes, SETTLED, historial, notificación
    else por debajo del umbral
      W->>DB: DETECTED, historial, notificación
    end
    W->>DB: recibo PROCESSED y commit (la base verifica el cuadre)
  end
```

1. **Enrutado.** `ProcessCustodyEventsUseCase` asocia cada recibo a su orden por la dirección de destino y lo aplica a la transferencia, identificada por `(network, tx_hash, log_index)`.
2. **Orden de llegada.** Los eventos pueden llegar en cualquier orden:
   - confirmaciones antes de la detección: crean la transferencia;
   - una observación más antigua: nunca baja el conteo;
   - varias con el mismo `event_at`: conservan el conteo más alto.

   Solo cuentan como conflicto unos datos de transferencia distintos o una observación más nueva con menos confirmaciones.
3. **Elegibilidad.** Se usa la hora on-chain `occurred_at`, no la de llegada: `created_at <= occurred_at < expires_at`. Una transferencia detectada a tiempo no vence mientras espera confirmaciones.
4. **Liquidación.** Con 12 confirmaciones la orden pasa por `CONFIRMED` a `SETTLED` en la misma transacción: débito a `CUSTODY_ASSET` y crédito a `MERCHANT_LIABILITY` del comercio, 100 USDC cada uno.
5. **Espera de seguridad.** La liquidación espera mientras otro recibo de la misma dirección siga pendiente, agotado o en cuarentena, y nunca ocurre para una transferencia en conflicto o revertida.
6. **Resultado:** la orden queda `SETTLED`, y `GET /api/v1/merchants/{id}/balances/USDC` devuelve `"balance":"100000000","decimals":6`.

**Concurrencia y recuperación.**
- Los bloqueos se toman siempre en el mismo orden: transferencia, dirección, orden y recibo. La recepción toma los mismos bloqueos de transferencia y dirección, así que una reorganización aceptada en paralelo se ve siempre antes de liquidar.
- Índices únicos rechazan una segunda liquidación aunque fallara la lógica de la aplicación.
- Si un worker cae, su trabajo vuelve a quedar disponible cuando vence el lease.
- Un worker atrasado ya no tiene un fencing token válido y no escribe nada.

### 4.4 Reorganización y reverso
**Disparador:** un `TRANSFER_REORGED` con el mismo `tx_hash` y `log_index`.

1. **Transferencia revertida.** Queda marcada como revertida de forma definitiva y nunca se vuelve a acreditar automáticamente.
2. **Si ya estaba liquidada.** Se añade un único asiento de reverso exacto: débito al pasivo del comercio y crédito a custodia, 100 USDC. La orden pasa a `ON_HOLD` con motivo `REORGANIZED` y el saldo vuelve a `0`. El asiento original nunca se modifica.
3. **Si aún no estaba liquidada.** La orden vuelve a `AWAITING_PAYMENT`, o a `EXPIRED` si ya venció, o a `ON_HOLD` si estaba retenida. No se escribe ningún asiento.
4. **Repeticiones.** Reorganizaciones repetidas o concurrentes producen un solo reverso, porque la referencia al asiento original es única.

### 4.5 Notificación al comercio
**Disparador:** cada cambio de estado guarda una notificación inmutable en la misma transacción (outbox transaccional). El worker de envío corre cada segundo.

1. **Orden.** El worker toma las notificaciones pendientes respetando la secuencia de cada orden: un estado posterior nunca se entrega antes que uno anterior.
2. **Envío.** Envía los bytes guardados con `X-Notification-Id` y `X-TumiPay-Signature: sha256=<hex>`, fuera de cualquier transacción.
   - En modo `PUBLIC` solo contacta hosts HTTPS permitidos que resuelvan a IP públicas; en `SIMULATION` todo va al receptor de demo.
   - No sigue redirecciones.
   - Timeouts: 2 s de conexión y 5 s de respuesta.
3. **Resultado del envío.**
   - `2xx`: la notificación queda `DELIVERED`.
   - Error de transporte, `408`, `425`, `429` o `5xx`: se reintenta con backoff exponencial con jitter, hasta 300 s y como máximo 8 intentos.
   - Cualquier otra respuesta: la notificación falla y bloquea las siguientes de esa orden hasta que un operador ejecute `SELECT redrive_notification('<id>', 'incident-ref')`.
4. **Al menos una vez.** El comercio debe deduplicar por `X-Notification-Id`. La entrega nunca afecta a órdenes, liquidaciones ni saldos.

**Fallos de un worker.**
- Un ciclo que falla hace rollback completo y el programador sigue funcionando: el trabajo no reclamado sigue pendiente y el reclamado vuelve al vencer su lease.
- Los fallos transitorios de base de datos (timeouts, falta de conexión) se registran una vez como `WARN`. Cualquier otro fallo se registra como `ERROR` con su traza.
- Las asignaciones y los eventos agotados tienen funciones equivalentes y auditadas: `redrive_address_allocation` y `redrive_custody_event`.

### 4.6 Escenarios excepcionales
| Escenario | Resultado |
|---|---|
| Pago menor o mayor al esperado | `ON_HOLD` (`UNDERPAYMENT` / `OVERPAYMENT`); nunca se acredita parcialmente |
| Pago posterior a `expires_at`, o anterior a la orden | `ON_HOLD` (`LATE_PAYMENT` / `BEFORE_CREATION`) |
| Pago hecho a tiempo pero informado tras vencer | `EXPIRED` continúa a `DETECTED` o `CONFIRMED` y se liquida normalmente |
| Segunda transferencia a la misma dirección | `ON_HOLD` (`MULTIPLE_TRANSFERS`); las transferencias nunca se suman y una liquidación válida se conserva |
| Contrato de token desconocido en la red | `ON_HOLD` (`INVALID_ASSET_NETWORK`) |
| Mismo `event_id` con otros bytes, o datos de transferencia cambiados | `409` código `108`; `ON_HOLD` (`CONFLICTING_TRANSFER_FACTS`) |
| Evento duplicado | Devuelve el recibo original; no crea otra transferencia, transición ni notificación |
| Pago a una orden cuya asignación falló | `ON_HOLD` (`PROCESSING_FAILED`) |
| Reorganización después de liquidar | Asiento de reverso; `ON_HOLD` (`REORGANIZED`) |

---

## 5. Base de datos

Las migraciones Flyway `V1` a `V7` (en `infrastructure/driven-adapters/persistence/src/main/resources/db/migration`) crean 25 tablas. Hibernate solo valida el esquema.

```mermaid
erDiagram
  merchant ||--o{ pay_in : tiene
  payer ||--|| pay_in : "datos de"
  asset ||--o{ asset_network : "desplegado como"
  network ||--o{ asset_network : aloja
  asset_network ||--o{ pay_in : denomina
  pay_in ||--o| api_idempotency : "creada con clave"
  pay_in ||--o| address_request : "trabajo de asignación"
  pay_in ||--o| deposit_address : "se paga en"
  address_guard ||--o| deposit_address : vincula
  pay_in ||--o{ transfer : "transferencias"
  transfer_guard ||..o| transfer : "misma identidad"
  transfer_guard ||..o{ custody_event : observaciones
  custody_event ||--o{ custody_event_conflict : "bytes distintos"
  pay_in ||--o{ state_history : historial
  state_history ||--o| outbox_notification : notifica
  outbox_notification ||--|| notification_delivery : "trabajo de envío"
  notification_delivery ||--o{ notification_attempt : intentos
  merchant ||--o{ ledger_account : "titular del pasivo"
  asset_network ||--o{ ledger_account : "por despliegue"
  pay_in ||--o{ journal_entry : "liquidación o reverso"
  journal_entry ||--o| journal_entry : "revertido por"
  journal_entry ||--|{ ledger_posting : "dos apuntes"
  ledger_account ||--o{ ledger_posting : "se apunta en"
```
Las líneas punteadas se relacionan por la identidad de la transferencia bajo bloqueos compartidos, no por claves foráneas, porque el proveedor puede informar de una transferencia antes de que alguna orden tenga esa dirección. El diagrama omite `pay_in_metadata` y las tres tablas de auditoría de redrive.

| Grupo | Tabla | Para qué sirve |
|---|---|---|
| Comercios y pagadores | `merchant` | Comercio configurado y referencia a su clave de firma (nunca el secreto) |
| | `payer` | Datos inmutables del pagador de cada orden |
| Activos y redes | `asset`, `network` | Stablecoins y redes soportadas; `network.required_confirmations` (Ethereum 12, Polygon 128) |
| | `asset_network` | Un despliegue: contrato del token, decimales y monto máximo en una red |
| Pay-ins y direcciones | `pay_in` | La orden: condiciones acordadas, estado, motivos de retención y referencias a liquidación y reverso |
| | `pay_in_metadata` | Metadatos clave/valor del comercio |
| | `api_idempotency` | Clave de idempotencia, huella de la petición y respuesta exacta |
| | `address_request` | Trabajo de asignación de dirección con lease y reintentos |
| | `address_guard`, `deposit_address` | Vínculo permanente de una dirección con una sola orden |
| Eventos y transferencias | `custody_event` | Inbox: bytes firmados exactos, datos interpretados y estado de procesamiento |
| | `custody_event_conflict` | Bytes distintos recibidos para un `event_id` conocido |
| | `transfer_guard` | Identidad canónica de la transferencia, sus primeros datos y las marcas de revertida o en conflicto |
| | `transfer` | La transferencia vista desde su orden: monto, confirmaciones, reorganización |
| Historial | `state_history` | Transiciones ordenadas e inmutables con su efecto financiero |
| Ledger | `ledger_account` | `CUSTODY_ASSET` por despliegue; `MERCHANT_LIABILITY` por comercio y despliegue |
| | `journal_entry` | Una liquidación o un reverso |
| | `ledger_posting` | Los apuntes de débito y crédito |
| Notificaciones y recuperación | `outbox_notification` | Notificación inmutable con su secuencia por orden |
| | `notification_delivery`, `notification_attempt` | Estado de entrega, lease y reintentos; registro de cada intento |
| | `address_request_redrive`, `custody_event_redrive`, `notification_redrive` | Auditoría de las reactivaciones del operador |

### Ledger de partida doble
**El ledger es la única fuente de verdad del saldo del comercio.** No existe una columna de saldo: el saldo es la suma de créditos menos débitos en las cuentas de pasivo del comercio.

| Asiento | Cuenta | Débito | Crédito |
|---|---|---:|---:|
| Liquidación | `CUSTODY_ASSET` (USDC en Ethereum) | 100000000 | |
| Liquidación | `MERCHANT_LIABILITY` (comercio, USDC en Ethereum) | | 100000000 |
| Reverso | `MERCHANT_LIABILITY` (comercio, USDC en Ethereum) | 100000000 | |
| Reverso | `CUSTODY_ASSET` (USDC en Ethereum) | | 100000000 |

Tras la liquidación el saldo es 100 USDC; tras el reverso, 0.
- **Precisión.** Los montos son `BigInteger` en Java y `NUMERIC(78,0)` en PostgreSQL, acotados a uint256.
- **Varios decimales.** Si un activo tiene despliegues con distintos decimales, los saldos se reescalan exactamente a la mayor precisión, sin redondear.

**Integridad garantizada por PostgreSQL**, con independencia de la aplicación:
- **Solo inserción.** Las filas del ledger, el historial, los pagadores, las direcciones, el outbox y la auditoría no se pueden modificar: `UPDATE` o `DELETE` fallan con SQLSTATE 55000.
- **Cuadre al confirmar.** Un trigger diferido comprueba en el commit que:
  - cada asiento tenga exactamente un débito y un crédito del mismo monto en las cuentas correctas;
  - una liquidación corresponda a su orden y a una transferencia registrada;
  - un reverso invierta exactamente el original.
- **Unicidad.** Índices únicos permiten:
  - una liquidación por orden y por transferencia, y un reverso por liquidación;
  - una orden por `(merchant, client_order_id)` y una clave por `(merchant, Idempotency-Key)`;
  - un recibo por `(provider, event_id)`.
- **Roles separados.** Las migraciones se ejecutan con el rol propietario `tumipay_migration`. La aplicación usa `tumipay_runtime`, que no puede modificar ni borrar el ledger, desactivar triggers, vaciar tablas ni ejecutar las funciones de redrive.

**Consultar una orden** (`docker compose exec postgres psql -U tumipay_migration -d tumipay`):
```sql
\set pay_in_id '<pay_in_id>'
SELECT sequence, previous_state, state, reason, hold_reasons, financial_effect
FROM state_history WHERE pay_in_id = :'pay_in_id' ORDER BY sequence;

SELECT j.kind, j.amount, p.side, a.account_type
FROM journal_entry j
JOIN ledger_posting p ON p.entry_id = j.id
JOIN ledger_account a ON a.id = p.account_id
WHERE j.pay_in_id = :'pay_in_id' ORDER BY j.recorded_at, p.side DESC;
```

---

## 6. API

El [contrato OpenAPI](api/openapi.yaml) es la definición oficial; el servicio también lo publica en `GET /openapi.yaml`.

| Endpoint | Uso |
|---|---|
| `POST /api/v1/pay-ins` | Crea un pay-in o repite la respuesta con el mismo `Idempotency-Key` |
| `GET /api/v1/pay-ins/{pay_in_id}` | Orden con las primeras páginas de transferencias e historial |
| `GET /api/v1/pay-ins/{pay_in_id}/transfers` | Transferencias on-chain, paginadas por cursor |
| `GET /api/v1/pay-ins/{pay_in_id}/state-history` | Historial de estados, paginado por cursor |
| `GET /api/v1/merchants/{merchant_id}/balances/{asset_code}` | Saldo calculado a partir del ledger |
| `POST /api/v1/custody/events` | Recepción de eventos firmados del proveedor |
| `GET /actuator/health`, `/actuator/metrics` (puerto 8081) | Salud y métricas, por ejemplo `tumipay.notifications{status}` |

**Convenciones:**
- **Montos:** cadenas enteras en unidades mínimas (`"100000000"` con `"decimals":6`). Nunca se usa punto flotante.
- **Idempotencia:** `Idempotency-Key` es obligatorio al crear y es propio de cada comercio. Los eventos de custodia se deduplican por `event_id`, y las notificaciones mantienen un `X-Notification-Id` estable.
- **Firmas:**
  - los eventos de custodia llevan `X-Custody-Signature: sha256=<hex>`, el HMAC-SHA256 del cuerpo exacto con `CUSTODY_WEBHOOK_SECRET`;
  - los webhooks al comercio llevan `X-TumiPay-Signature`, calculado igual con la clave del comercio.
- **Sobre de respuesta:** toda respuesta es `{"response_code","response_message","payload"}` en `snake_case`; el éxito es `"000"` con `"Successful operation"`.
- **Errores:** traen un nombre `error` estable, el `correlation_id` y los `fields` inválidos, nunca los valores enviados.
- **Correlación:** toda respuesta lleva `X-Correlation-Id`, que también aparece en los logs.

**Qué garantiza la firma HMAC y qué no.**
- **Garantiza:** que el evento lo emitió quien conoce el secreto y que los bytes no cambiaron.
- **No incluye fecha firmada.** Quien capture un cuerpo válido puede reenviarlo sin límite de tiempo. Ese reenvío no tiene efecto, porque el mismo `event_id` devuelve el recibo original y los recibos se conservan de forma permanente.
- **No sirve para fabricar eventos.** Inventar un evento nuevo o alterar uno exige conocer el secreto.
- **No protege la confidencialidad.** Para eso hace falta TLS en el transporte.
- **Webhooks salientes.** Ocurre lo mismo con los webhooks al comercio: el comercio debe deduplicar por `X-Notification-Id` y descartar secuencias antiguas.

<a id="error-codes"></a>
### Códigos de error
| Código | Significado | Código | Significado |
|---|---|---|---|
| `100` | Petición inválida | `108` | Conflicto en un evento del proveedor |
| `101` | Activo o red no soportados | `109` | Custodia no disponible temporalmente |
| `102` | Comercio no encontrado | `110` | Fallo definitivo de custodia |
| `103` | Clave de idempotencia reutilizada con otra petición | `111` | Almacenamiento no disponible |
| `104` | `client_order_id` ya usado | `112` | Recurso no encontrado |
| `105` | Creación en curso | `113` | Petición demasiado grande |
| `106` | Pay-in no encontrado | `114` | Error interno |
| `107` | Firma inválida | | |

---

## 7. Pruebas y calidad

### Postman y Newman
`postman/` contiene dos colecciones que comparten un entorno sintético (`local-synthetic.postman_environment.json`) y el script `run-newman.sh`:

| Colección | Para qué sirve |
|---|---|
| `tumipay-api-manual.postman_collection.json` — *TumiPay - API Manual* | Explorar la API. Tiene 34 peticiones por capacidad (creación, consulta, eventos de custodia, saldos, operación y receptor de demo), con casos de éxito y de error y respuestas de ejemplo reales. Cada petición explica su flujo interno, las tablas que toca, la transacción, las transiciones, el efecto financiero y los errores. |
| `tumipay-business-flows-e2e.postman_collection.json` — *TumiPay - Business Flows E2E* | Validar flujos de negocio. Tiene 17 escenarios independientes con aserciones: cada uno toma su propia línea base de saldo y genera sus propias claves, `event_id`, hashes y marcas de tiempo. |

Las dos colecciones firman automáticamente cada `POST /api/v1/custody/events` con HMAC-SHA256 sobre el cuerpo exacto. Las peticiones que dependen de los workers consultan una vez por segundo, con un máximo de intentos, hasta ver el estado esperado.

**Preparar Postman.**
1. Arranca el stack en modo simulación (sección 3): `docker compose --profile simulation up --build -d`.
2. Importa las dos colecciones y el entorno, y selecciona el entorno *TumiPay local (sintético)*.
3. En el entorno, copia en `custody_webhook_secret` el valor de `CUSTODY_WEBHOOK_SECRET` de tu `.env`. Comprueba también que `webhook_host` figura en `WEBHOOK_ALLOWED_HOSTS`. No guardes el secreto en Git.

**Peticiones sueltas.** En la colección manual, envía primero `1.1 Crear pay-in de 100 USDC`: guarda el `pay_in_id`, la dirección y un `tx_hash` para el resto. Después envía cualquier petición en el orden numerado.

**Primer recorrido (colección manual).**

| Paso | Petición | Qué observar |
|---|---|---|
| 1. Crear un pay-in de 100 USDC | `1.1` | 201, estado `AWAITING_PAYMENT` |
| 2. Obtener la dirección de depósito | respuesta de `1.1` o `2.1` | `deposit_address` e instrucciones de pago |
| 3. Simular la transferencia | `3.1` | 202 con `receipt_id` |
| 4. Ver DETECTED | `2.1` | `state: DETECTED` (repite si aún no cambió) |
| 5. Simular confirmaciones suficientes | `3.2` | 202 |
| 6. Ver SETTLED | `2.1`, `2.2` | `SETTLED`; el historial muestra `financial_effect: SETTLEMENT` |
| 7. Verificar el saldo | `4.1` | saldo anterior + `100000000` |
| 8. Simular una reorganización | `3.4` | 202 |
| 9. Ver el reverso y ON_HOLD | `2.1`, `2.2`, `4.1` | `ON_HOLD` con `REORGANIZED`, efecto `REVERSAL` y el saldo vuelve a su valor anterior |
| 10. Ver los webhooks del comercio | `6.1` | una notificación firmada por transición, en orden |

**Escenarios completos (Collection Runner).** En la colección E2E, clic derecho sobre una carpeta → *Run folder*. Cada carpeta funciona sola; la descripción de cada una explica su objetivo, sus precondiciones, la secuencia, las transiciones, el efecto financiero, las notificaciones y cómo interpretar el resultado. Excepción: la carpeta 16 necesita antes el redrive manual del operador (SQL en su descripción) sobre la notificación que falla en la 15.

| Carpetas | Escenarios |
|---|---|
| 00–02 | Comprobación del entorno; ciclo completo con liquidación y webhooks; creación idempotente y eventos duplicados |
| 03–05 | Validación, firma y paginación; activo o red no soportados; eventos desordenados y confirmaciones repetidas |
| 06–09 | Pago menor; pago mayor; varias transferencias; expiración y pago tardío |
| 10–13 | Reorganización antes de liquidar; reorganización con reverso; evento en conflicto; conciliación del saldo |
| 14–16 | Reintentos de webhooks; fallo definitivo; recuperación tras el redrive |

**Newman.**
```bash
postman/run-newman.sh                                   # E2E completa, redrive automático y colección manual
postman/run-newman.sh "11 Reorganización después de liquidar, con reverso"   # un solo escenario
```
El script lee el secreto de `.env` y lo escribe solo en un archivo temporal con permisos `0600`. Termina con error ante cualquier aserción fallida.

**Inspeccionar los resultados.**
- **Base de datos:** `docker compose exec postgres psql -U tumipay_migration -d tumipay`, con las consultas de la sección 5 (`state_history`, `journal_entry`/`ledger_posting`, `notification_delivery`).
- **Webhooks:** `GET http://localhost:8090/notifications` (petición `6.1`).
- **Logs:** `docker compose logs -f application`.
- **Métricas:** `5.3` y `5.4`.

**Qué no demuestra Postman.** Las peticiones son secuenciales. Por eso no prueban la seguridad ante concurrencia, la integridad impuesta por PostgreSQL ni la recuperación tras caídas; eso lo cubren las pruebas de integración descritas a continuación.

### Pruebas automatizadas
```bash
./gradlew test               # unitarias, HTTP y de arquitectura; no necesita Docker
./gradlew integrationTest    # integración contra PostgreSQL real con Testcontainers (necesita Docker)
npm ci --ignore-scripts && npm run validate:spec && npm run lint:api
./gradlew clean build integrationTest validateStructure spotlessCheck jacocoMergedReport   # gate completo
```

**Dos tipos de evidencia.**
- **Newman** recorre escenarios de extremo a extremo, uno detrás de otro, contra el servicio en ejecución.
- **Pruebas de integración contra PostgreSQL.** La concurrencia no se puede demostrar así, de modo que estas pruebas provocan carreras reales con conexiones independientes y barreras: liquidaciones simultáneas, reorganizaciones simultáneas, liquidación contra reorganización o expiración, workers compitiendo, fencing de leases y transacciones que superan su plazo.

| Escenario exigido | Pruebas de integración (ejemplos) |
|---|---|
| Evento duplicado | `concurrentIdenticalDeliveriesStoreOneReceipt` |
| Eventos desordenados | `confirmationsBeforeOlderDetectionDoNotRegress`, `concurrentWorkersFoldingConfirmationsSharingOneEventAtSettleOnce` |
| Reorganización | `reorganizationAfterSettlementAppendsOneExactReversal`, `concurrentReorganizationsReverseOnce` |
| Pago menor o mayor | `underpaymentOverpaymentAndLateArrivalAreHeld` |
| Expiración | `expirationRacingAnOnTimeThresholdObservationSettlesExactlyOnce` |
| Concurrencia en la acreditación | `concurrentWorkersSettleOnceAcrossIndependentTransactions`, `settlementRacingReorganizationIngestionNeverLeavesUncompensatedCredit` |

### Integración continua y calidad del código
**CI.** `.github/workflows/ci.yaml` es un workflow de GitHub Actions sobre `ubuntu-24.04`, con acciones fijadas por SHA, permisos de solo lectura y sin credenciales persistidas. Hace lo siguiente:
1. Verifica que solo se versionan los Markdown permitidos.
2. Instala las herramientas npm fijadas, sin scripts de ciclo de vida.
3. Valida OpenSpec y OpenAPI.
4. Ejecuta el gate completo, con Docker disponible para Testcontainers.
5. Publica los informes de pruebas, Checkstyle y cobertura.

**Cómo se asegura la calidad:**
- **Especificación primero.** Cada cambio de comportamiento se especifica en OpenSpec, validado en modo estricto, antes que el código.
- **Reglas automáticas:**
  - Checkstyle: tipos explícitos sin `var`, sin inyección por campo, sin `@Data` ni `@Setter`, complejidad ciclomática de 10 como máximo;
  - `verifyQualityRules`, que demuestra que esas reglas rechazan ejemplos incorrectos;
  - formato con google-java-format;
  - ArchUnit y `validateStructure` para los límites de la arquitectura.
- **Pruebas sobre lo real:** PostgreSQL real (nunca H2), MockMvc con la configuración JSON real y cobertura combinada con JaCoCo.
- **Base de datos como última defensa.** Las restricciones de PostgreSQL convierten un error financiero en un commit fallido.
- **Dependencias bloqueadas por módulo** y revisadas con Trivy.
- **Revisión humana** de cada fase y verificación final desde un checkout limpio.

### Resultados verificados
Checkout limpio del commit de este README, 2026-12-21:
- **Gate completo:** correcto, con 717 pruebas (609 unitarias, HTTP y de arquitectura, y 108 contra PostgreSQL) y 0 fallos u omitidas.
- **Cobertura:** 92,85 % de instrucciones y 81,66 % de ramas.
- **Contratos:** OpenSpec estricto y lint de OpenAPI, correctos.
- **Newman** desde un checkout limpio y un stack nuevo (2026-12-27): 290/290 aserciones en los escenarios E2E 00–15, 4/4 en la carpeta 16 tras el redrive y 76/76 en la colección manual. También se ejecutó cada escenario por separado y el recorrido de la sección «Primer recorrido».
- **Aceptación final previa:** creación y eventos concurrentes por HTTP, caída forzada del proceso con trabajo pendiente y conciliación SQL. Esta última comprobó que los débitos igualan a los créditos, que no hay liquidaciones duplicadas, que el saldo del ledger coincide con el de la API y que cada notificación se entregó una vez.

---

## 8. Decisiones, alcance y consideraciones

### Decisiones de diseño y compromisos técnicos
| Decisión | Por qué | Compromiso |
|---|---|---|
| **Arquitectura hexagonal** | Las reglas financieras son Java puro, probado sin Spring; un proveedor real solo sustituye un adaptador | Más tipos y cableado explícito |
| **Idempotencia persistente** | Guardar la huella de la petición y la respuesta exacta hace que un reintento devuelva lo mismo; los eventos se deduplican por `event_id` y bytes | Claves y recibos necesitan una política de retención futura |
| **Ledger de partida doble** | Todo saldo se explica con filas inmutables; las correcciones son asientos nuevos | Consultar el saldo suma apuntes (acotado por un índice de cobertura) |
| **Inbox y outbox transaccionales** | Respuesta rápida al proveedor, tolerancia a caídas y varios workers solo con PostgreSQL, sin broker | Latencia de sondeo (1 s) y un techo de rendimiento configurado |
| **Asignación síncrona en la creación** | El comercio recibe la dirección en la misma respuesta, como pide el contrato | La creación depende de la disponibilidad del proveedor; si falla, responde `503` y un worker reintenta |
| **Bloqueo pesimista en orden fijo** | Serializa cada orden, así la liquidación siempre ve una reorganización concurrente; los índices únicos son la última defensa | Una misma orden no se procesa en paralelo |
| **HMAC sobre bytes exactos, sin fecha firmada** | Se verifica antes de interpretar, en tiempo constante; secretos solo desde el entorno, nunca en logs | Un cuerpo capturado puede reenviarse; la idempotencia lo hace inocuo |
| **Reintentos acotados y leases** | Todo reintento para a los 8 intentos con backoff acotado; los fencing tokens frenan a workers atrasados; lo agotado requiere un redrive auditado | Sin circuit breaker |
| **Separación de roles de base de datos** | El rol de la aplicación no puede desactivar triggers del ledger ni reescribir historial | Las operaciones manuales necesitan el rol propietario |
| **Varias transferencias a una dirección** | Nunca se suman ni se acreditan parcialmente; la segunda transferencia retiene la orden y una liquidación válida se conserva | Requiere revisión manual |

Se reutilizan las capacidades del framework siempre que existen: Bean Validation, Jackson, `RestClient`, `TransactionTemplate`, el scheduling de Spring y `javax.crypto.Mac`. Solo son propios el resolvedor DNS que impide SSRF y una validación estricta del texto JSON, porque el framework no los ofrece.

### Supuestos
- **Proveedor de custodia.** Es de confianza respecto de los datos que firma. El simulador deriva las direcciones de forma determinista a partir del ID de la orden.
- **Redes EVM.** Ethereum y Polygon son redes EVM: una transferencia se identifica por `(network, tx_hash, log_index)`. Stellar, que el enunciado cita como ejemplo, necesitaría otro modelo de identidad y no está incluida.
- **Finalidad.** Los umbrales de confirmaciones (Ethereum 12, Polygon 128) son una política de riesgo, no una finalidad garantizada; por eso las reorganizaciones se gestionan incluso después de liquidar.
- **Comercios.** Están preconfigurados, y su alta queda fuera de la API.

### Fuera del alcance
- **Excluido por el enunciado:**
  - autenticación y autorización de usuarios finales;
  - custodia de llaves privadas, firma o difusión de transacciones;
  - integración real con un proveedor de custodia (se simula con un adaptador);
  - conversión a fiat, payouts e interfaces gráficas.
- **Valor agregado opcional no implementado:**
  - adaptador de lectura on-chain con web3j;
  - procesamiento con Kafka o RabbitMQ;
  - circuit breaker.

  Sí se entregan Docker Compose, reintentos y timeouts.

### Consideraciones para producción
No hay defectos conocidos abiertos: los tres que encontró la prueba de aceptación final se corrigieron con pruebas de regresión. Lo siguiente debe resolverse antes de operar con dinero real.

**Seguridad:**
- **La API no autentica a los comercios:** `merchant_id` no es autorización. Es coherente con el enunciado, pero en producción es imprescindible. Mientras tanto, despliégalo solo en un entorno de evaluación privado.
- **Firma de custodia:**
  - no tiene fecha firmada;
  - usa un único secreto compartido, que se rota reiniciando;
  - el transporte debe ir por TLS.
- **Advisories pendientes en Spring Framework 6.2.19.** Ninguna versión 6.2 las corrige; solo Spring Framework 7 (Spring Boot 4), una migración mayor que no se hizo. El servicio no cumple sus condiciones de explotación, y una regla de arquitectura hace fallar la build si se introducen las APIs afectadas.

  | CVE | Severidad | Condición de explotación |
  |---|---|---|
  | CVE-2026-47884 | Crítica | Usar `XsltView` con una ruta que renderice vistas |
  | CVE-2026-47890 | Crítica | Server-Sent Events con fragmentos de vista |
  | CVE-2026-59281 | Media | Renderizar en HTML los errores de validación con escape activado |

  HttpClient, HttpCore y Log4j API ya están en versiones corregidas.
- **Herramientas de build.** Checkstyle y Spotless traen versiones de Guava, plexus-utils y commons-lang3 con advisories conocidas. No forman parte del artefacto desplegado.
- **Receptor de demo.** Su endpoint de control no tiene autenticación; es solo para simulación local.

**Operación:**
- **Órdenes retenidas.** No hay herramienta para resolver órdenes `ON_HOLD` ni flujo de devolución: la revisión del operador ocurre fuera del servicio.
- **Reorganizaciones.** Si una transacción revertida se vuelve a incluir en la cadena, no se modela: la identidad revertida queda terminal.
- **Retención.** El inbox, el outbox y las claves de idempotencia no tienen política de retención.
- **Métricas.** Las métricas de pendientes cuentan filas en cada consulta.

**Escalabilidad:**
- **Techo configurado.** El rendimiento de los workers está limitado por configuración (lotes de 20 por segundo).
- **Órdenes calientes.** Una orden con mucho tráfico se serializa en su bloqueo de fila.
- **Varias instancias.** Los workers están diseñados para coordinarse entre instancias, pero solo se ha probado con workers concurrentes en las pruebas de integración, no con varias instancias desplegadas.

**Despliegue propuesto (no implementado):**
1. Gate y escaneo de imagen en cada pull request.
2. Una imagen firmada por commit.
3. Secretos desde un gestor de secretos.
4. Migraciones primero, con cambios expand/contract.
5. Despliegue gradual con readiness en `/actuator/health`.
6. Alertas sobre trabajo agotado o en cuarentena.
7. Rollback solo de la aplicación.

### Rendimiento medido
Son ejecuciones únicas en local: Apple M4 Max con Docker Desktop (14 CPU, 7,65 GiB), configuración por defecto de Compose y el cliente de carga en la misma máquina. No demuestran la capacidad en producción.

| Operación (1000 órdenes, 16 clientes) | Rendimiento | p95 |
|---|---:|---:|
| Crear pay-in con asignación de dirección | 928 req/s | 29,9 ms |
| Lecturas (detalle, transferencias, historial) | 4107 req/s | 6,7 ms |
| Recepción de eventos de custodia | 2279–2784 req/s | 8,9–11,0 ms |
| Consulta de saldo | 4159 req/s | 6,2 ms |

- **Liquidación.** Las 1000 órdenes se liquidaron exactamente una vez, con 0 deadlocks y 0 logs de error.
- **Procesamiento en segundo plano.** Tardó 53,4 s en liquidar (unas 19 por segundo) y 155 s en entregar 5100 notificaciones (unas 33 por segundo). Ambos ritmos los limita la configuración, no la CPU.
- **`EXPLAIN ANALYZE`.** Con unas 21 000 órdenes, búsquedas, páginas, reclamos de trabajo y saldo quedaron entre 0,005 ms y 1,3 ms, después de dividir el reclamo del outbox en dos consultas por índice (antes tardaba 15 ms).

### Más información
- [`openspec/changes/stablecoin-payins`](openspec/changes/stablecoin-payins): propuesta, decisiones de diseño, requisitos por capacidad y tareas.
- [`api/openapi.yaml`](api/openapi.yaml): contrato HTTP.
- [`AGENTS.md`](AGENTS.md): reglas de ingeniería que siguió el agente de IA. [`AI-USAGE.md`](AI-USAGE.md): cómo se usó y se validó la asistencia de IA.

**Licencia.** No se ha elegido ninguna; todos los derechos reservados por el propietario.
