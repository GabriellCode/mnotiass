# MNotiAss — Motor de Notificacoes Assincronas

Motor de notificacoes assincronas com fila de eventos, politica de **Retry com backoff exponencial**, simulacao controlada de falhas, **Dead Letter Queue (DLQ)** com **endpoint de reprocessamento (individual e em lote)**, seguranca com **Spring Security (JWT, RBAC, anti-IDOR e Rate Limiting)**, painel operacional em **Node.js** e suite completa de **testes de escalabilidade (100 / 1.000 / 10.000 / 100.000) e seguranca (ataque por ID e sobrecarga)** pronta para **Docker**.

## Arquitetura

- **Backend (`backend/`)**: Java 21 + Spring Boot 3.4 + Virtual Threads + Spring Security + Spring Data JPA + Spring AMQP.
  - **Modo Docker / Producao (`APP_BROKER_MODE=rabbitmq`)**: PostgreSQL 16 + RabbitMQ 3.13 com exchanges/filas dedicadas (`notifications.queue`, `notifications.retry.queue` com TTL, `notifications.dlq`).
  - **Modo Local / Standalone (`SPRING_PROFILES_ACTIVE=local`)**: H2 em memoria + fila limitada em memoria com Virtual Threads e agendador de retry exponencial (permite rodar sem dependencias externas).
- **Frontend (`frontend/`)**: Servidor Node.js (Express) na porta `3000` com proxy transparente `/api/*` e console operacional limpo (Fila/Eventos, DLQ com Reprocessamento, Auditoria de Seguranca).
- **Testes (`tests/`)**:
  - Scripts **Grafana k6** (`tests/k6/scalability.js`, `attack-idor.js`, `attack-overload.js`) integrados ao `docker-compose.yml` (`profile: tests`).
  - Runner automatizado em **Node.js** (`tests/run-suite.mjs`) com Dockerfile proprio (`docker-compose.test.yml`) que gera relatorio JSON em `tests/results/report.json`.

## Contas Padrao (Seed)

| Usuario    | Senha       | Perfil          | Permissoes                                           |
|------------|-------------|-----------------|------------------------------------------------------|
| `admin`    | `Admin@123` | `ROLE_ADMIN`    | Acesso total (fila, DLQ, reprocessamento, auditoria) |
| `operador` | `Oper@123`  | `ROLE_OPERATOR` | Fila, DLQ, reprocessamento e auditoria               |
| `cliente1` | `Cli1@123`  | `ROLE_USER`     | Apenas proprias notificacoes (isolamento anti-IDOR)  |
| `cliente2` | `Cli2@123`  | `ROLE_USER`     | Apenas proprias notificacoes (isolamento anti-IDOR)  |

## Principais Endpoints

| Metodo | Rota                          | Descricao                                      | Acesso            |
|--------|-------------------------------|------------------------------------------------|-------------------|
| `POST` | `/api/auth/login`             | Autenticacao JWT                               | Publico           |
| `POST` | `/api/auth/register`          | Cadastro de novo usuario (`ROLE_USER`)         | Publico           |
| `POST` | `/api/notifications`          | Enfileira notificacao (suporta `Idempotency-Key`) | Autenticado    |
| `GET`  | `/api/notifications`          | Lista eventos (filtrado por dono se `ROLE_USER`) | Autenticado     |
| `GET`  | `/api/notifications/{id}`     | Detalhe + historico de retries (com defesa IDOR) | Dono/Admin/Oper |
| `GET`  | `/api/dlq`                    | Lista eventos na Dead Letter Queue             | Admin / Operator  |
| `POST` | `/api/dlq/{id}/reprocess`     | Reprocessa evento especifico da DLQ            | Admin / Operator  |
| `POST` | `/api/dlq/reprocess-all`      | Reprocessa todos os eventos da DLQ             | Admin / Operator  |
| `GET`  | `/api/metrics`                | Metricas de fila, status e contadores de seguranca | Autenticado   |
| `GET`  | `/api/security/events`        | Log de auditoria (IDOR, Rate Limit, Sondagens) | Admin / Operator  |

## Execucao com Docker

### 1. Subir toda a aplicacao (Postgres + RabbitMQ + Backend + Frontend)
```bash
docker compose up --build -d
```
- Console Operacional (Node.js): http://localhost:3000
- Backend API (Spring Boot): http://localhost:8080
- RabbitMQ Management: http://localhost:15672 (`mnotiass` / `mnotiass_rabbit_pass`)

### 2. Rodar testes completos no Docker (Escalabilidade + Ataque por ID + Sobrecarga)
```bash
# Suite completa (Node runner em container Docker): 100, 1000, 10000, 100000 + IDOR + Overload
docker compose -f docker-compose.yml -f docker-compose.test.yml --profile tests up --build --abort-on-container-exit test-runner

# Ou via Grafana k6 em Docker:
SCALE_LEVEL=100 docker compose -f docker-compose.yml -f docker-compose.test.yml --profile tests run --rm k6-tests run /scripts/scalability.js
SCALE_LEVEL=1000 docker compose -f docker-compose.yml -f docker-compose.test.yml --profile tests run --rm k6-tests run /scripts/scalability.js
SCALE_LEVEL=10000 docker compose -f docker-compose.yml -f docker-compose.test.yml --profile tests run --rm k6-tests run /scripts/scalability.js
SCALE_LEVEL=100000 docker compose -f docker-compose.yml -f docker-compose.test.yml --profile tests run --rm k6-tests run /scripts/scalability.js

# Ataques via k6:
docker compose -f docker-compose.yml -f docker-compose.test.yml --profile tests run --rm k6-tests run /scripts/attack-idor.js
docker compose -f docker-compose.yml -f docker-compose.test.yml --profile tests run --rm k6-tests run /scripts/attack-overload.js
```

## Execucao Local (sem Docker)

```bash
# 1. Backend (perfil local: H2 + fila em memoria com Virtual Threads)
cd backend
mvn spring-boot:run -Dspring-boot.run.profiles=local

# 2. Frontend Node.js
cd frontend
npm install
npm start

# 3. Suite de testes
cd tests
node run-suite.mjs
```

## Controles de Seguranca (Spring Security)

1. **Autenticacao Stateless JWT (HS256)** + senhas com **BCrypt**.
2. **Defesa contra Ataque por ID (IDOR / BOLA)**:
   - Identificadores `UUIDv4` nao-sequenciais.
   - Verificacao de propriedade no `NotificationService` (`ownerUsername`) com bloqueio `403 Forbidden` e registro em `SecurityAuditEvent` (`IDOR_BLOCKED`).
   - Deteccao de sondagens com IDs invalidos/sequenciais/SQLi (`INVALID_ID_PROBE`).
   - Isolamento de rotas administrativas (`/api/dlq/**`, `/api/security/**`) via `@PreAuthorize` e `SecurityFilterChain`.
3. **Defesa contra Sobrecarga (DoS / Flood / Payload Bomb)**:
   - `RateLimitFilter` com **Token Bucket** por cliente/IP (`429 Too Many Requests` + `Retry-After` + `X-RateLimit-*`).
   - Limite dedicado mais restritivo para `/api/auth/**` contra brute-force.
   - Bloqueio imediato de payloads acima de 64 KB (`413 Payload Too Large`).
   - Fila com limite de capacidade (backpressure `503 Service Unavailable`) e Virtual Threads no Tomcat.
4. **Headers de Seguranca**: `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Content-Security-Policy` e CORS restrito.
