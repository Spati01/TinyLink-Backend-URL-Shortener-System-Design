<div align="center">

# 🔗 TinyLink

### A compact URL shortener backend for learning system design

![Java](https://img.shields.io/badge/Java-17%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-Cache-DC382D?style=for-the-badge&logo=redis&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED?style=for-the-badge&logo=docker&logoColor=white)

**Shorten · Redirect · Cache · Rate-limit · Analyze**

[Quick Start](#-quick-start) •
[API](#-api-reference) •
[Architecture](#%EF%B8%8F-architecture) •
[Design Concepts](#-design-concepts) •
[Roadmap](#%EF%B8%8F-roadmap)

</div>

---

## 📖 Overview

TinyLink is a **Spring Boot REST API** that turns long URLs into short ones, using **Redis** for caching and distributed rate-limit state. It is intentionally small and easy to inspect.

> [!NOTE]
> TinyLink is a learning project and is not production-grade. See [Limitations](#%EF%B8%8F-limitations).

## ✨ Features

| | Feature | Description |
|:-:|---|---|
| ✂️ | **Shorten** | Base62 short codes or custom aliases |
| ↪️ | **Redirect** | `302 Found` to the original URL |
| ⏳ | **Expiry** | Optional expiration time per link |
| 📊 | **Analytics** | Click counts, stats and click events |
| 🚦 | **Rate limiting** | Per-client/IP limits on the shorten API |
| ⚡ | **Caching** | Redis lookups for short codes |
| 🧹 | **Cleanup** | Scheduled deactivation of expired links |

## 🏗️ Architecture

```mermaid
flowchart LR
    C([Client]) -->|HTTP| API[UrlShortenerController]
    subgraph Backend [Spring Boot :8080]
        API --> S[UrlShortenerService]
        API --> RL[RateLimitService]
        J[CleanupScheduler] --> S
        S --> M[(In-memory maps)]
    end
    S <-->|url cache| R[(Redis :6379)]
    RL <-->|rate-limit state| R
```

| Component | Responsibility |
|---|---|
| `UrlShortenerController` | HTTP endpoints |
| `UrlShortenerServiceImpl` | Code generation, storage, redirects, click tracking, stats, caching, cleanup |
| `RateLimitServiceImpl` | Limit checks, Redis state, in-memory fallback |
| `CleanupScheduler` | Runs expiry cleanup at a configured interval |
| `RedisConfig` | `RedisTemplate<String, Object>` and JSON serialization |

## 🚀 Quick Start

**Prerequisite:** Docker with Docker Compose

```bash
# Start the API and Redis
docker compose up --build backend redis

# Check that it is running
curl http://localhost:8080/api/health

# Stop
docker compose down
```

<details>
<summary><b>Run without containerizing the backend</b></summary>

Requires JDK 17+ and Maven.

```bash
docker compose up -d redis
cd backend
mvn test
mvn spring-boot:run
```

</details>

## 📡 API Reference

Base URL: `http://localhost:8080`

| Method | Endpoint | Description |
|:-:|---|---|
| 🟢 `POST` | `/api/shorten` | Create a short URL |
| 🔵 `GET` | `/api/{shortCode}` | Redirect to the original URL |
| 🔵 `GET` | `/api/stats/{shortCode}` | Basic stats |
| 🔵 `GET` | `/api/analytics/{shortCode}` | Click analytics |
| 🔴 `DELETE` | `/api/{shortCode}` | Delete a short URL |
| 🔵 `GET` | `/api/health` | Health check |

### Try it

**1. Create a short link** (`customAlias` and `expiresAt` are optional)

```bash
curl -X POST http://localhost:8080/api/shorten \
  -H "Content-Type: application/json" \
  -d '{
    "originalUrl": "https://example.com/very/long/url",
    "customAlias": "demo",
    "expiresAt": "2027-12-31T23:59:59"
  }'
```

The response includes `shortUrl`, `shortCode`, `originalUrl` and timestamps.

**2. Follow it**

```bash
curl -i http://localhost:8080/api/demo
```

**3. See the stats**

```bash
curl http://localhost:8080/api/stats/demo
```

**4. Delete it**

```bash
curl -X DELETE http://localhost:8080/api/demo
```

## 🔄 Request Flows

### Create

```mermaid
sequenceDiagram
    participant C as Client
    participant B as Backend
    participant R as Redis
    C->>B: POST /api/shorten
    B->>R: Check rate limit for client IP
    B->>B: Use alias or generate Base62 code
    B->>B: Store UrlData in memory
    B->>R: Cache shortCode → originalUrl
    B-->>C: Short URL details
```

### Redirect

```mermaid
flowchart TD
    A[GET /api/shortCode] --> B{In Redis cache?}
    B -->|Hit| F[Record click]
    B -->|Miss| C{In memory map?}
    C -->|No| X[404 Not Found]
    C -->|Yes| D{Expired?}
    D -->|Yes| E[Mark inactive] --> X
    D -->|No| F
    F --> G[302 Found]
```

## 🧠 Design Concepts

### Cache-Aside with Redis

| Purpose | Key | Value | TTL |
|---|---|---|---|
| URL cache | `url:{shortCode}` | Original URL | `tinylink.cache.ttl-minutes` |
| Rate limit | `ratelimit:{clientIp}` | `RateLimitData` | 1 hour |

The cache TTL clears cold entries, limits memory growth and helps avoid stale values after delete or expiry.

### Rate Limiting

- Per client IP, with configurable per-minute and per-hour thresholds
- State shared across instances through Redis
- Falls back to local memory if Redis is unavailable

> [!IMPORTANT]
> `requestCount` is a temporary rate-limit counter per **client**. `clickCount` is an analytics counter per **short URL**.

### Serialization

Jackson's Java Time module is explicitly configured so that `LocalDateTime` fields in `RateLimitData` serialize correctly.

## 🗂️ Data Models

| Model | Fields |
|---|---|
| `UrlData` | Original URL, short code, created/expiry timestamps, click count, creator IP, active flag |
| `ClickEvent` | Timestamp, IP address, user agent, referrer, optional country/city |
| `RateLimitData` | `requestCount`, `windowStart`, `lastRequest` |

The main store is in memory: `urlMappings` (code → `UrlData`) and `clickAnalytics` (code → list of `ClickEvent`).

## ⚙️ Configuration

File: `backend/src/main/resources/application.yml`

| Property | Controls |
|---|---|
| `tinylink.base-url` | Base URL for short links |
| `tinylink.short-code.length` | Code length |
| `tinylink.short-code.max-attempts` | Generation attempts |
| `tinylink.cache.ttl-minutes` | Cache TTL |
| `tinylink.rate-limit.requests-per-minute` | Per-minute limit |
| `tinylink.rate-limit.requests-per-hour` | Per-hour limit |
| `tinylink.cleanup.interval-minutes` | Cleanup frequency |
| `spring.data.redis.host` / `port` | Redis connection |

Docker Compose sets `SPRING_DATA_REDIS_HOST` and `SPRING_DATA_REDIS_PORT` for the backend.

## 📁 Project Structure

```text
backend/
├── src/main/java/com/shaybytes/tinylink/
│   ├── config/
│   ├── controllers/
│   ├── dto/
│   ├── models/
│   └── services/
├── src/main/resources/application.yml
├── Dockerfile
└── pom.xml
```

## ⚠️ Limitations

- Data is lost on backend restart (in-memory storage, no database)
- Hourly rate limiting is simplified
- Rate-limit updates are not fully atomic
- No authentication or ownership model
- Delete only marks URLs inactive, with no audit history
- Click analytics are not persisted

## 🗺️ Roadmap

- [ ] PostgreSQL or another persistent store
- [ ] Atomic rate limiting with Redis counters or Lua scripts
- [ ] Persistent analytics
- [ ] Controller and service tests
- [ ] Custom domains
- [ ] Ownership and admin features
- [ ] Observability and metrics

---

<div align="center">

⭐ **If TinyLink helped you learn something, give it a star!**

</div>
