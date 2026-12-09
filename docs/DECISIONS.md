## TEMPLATE ADR <Number>: <Short Title>
- **Context:** What problem or constraint were we facing? What did the spec or environment dictate?
- **Decision:** What did we decide to do?
- **Alternatives Considered:** What other options were evaluated, and why were they rejected?
- **Consequences:**
    - *Positive:* What do we gain (e.g. simplicity, speed, consistency)?
    - *Trade-offs:* What complexity or limitations does this introduce?

## ADR 001: Monolith-First Multi-Module Strategy
- **Context:** The ultimate target is a 3-service distributed architecture (Inventory, Catalog, Simulator). 
  - Starting with 3 separate distributed services immediately adds premature distributed transaction and networking complexity before proving concurrency safety.
- **Decision:** Build the entire inventory write path and database schema first inside a single `inventory-service` module. Split into `store-catalog-service` and `order-payment-simulator` in Phase 4 via Kafka events.
- **Alternatives Considered:** Distributed microservices from day one.
- **Consequences:**
  - *Positive:* Instant iteration, simple debugging of race conditions and atomic SQL without network latency.
  - *Trade-offs:* Requires a conscious refactoring step in Phase 4 (Steps 81–85) to extract the read path into a separate service.

## ADR 002: Spring Boot 4.1.3 version choosing strategy
- **Context:** What spring boot version to choose ?
  - Spring boot line 3.5.x --> End of life already
  - Spring boot line 4.0.x --> Ends soon
  - Spring boot line 4.1.x --> Actively supported
  - Spring boot line 4.2.0 --> very recently released
- **Decision:** Current Active line spring initializer given which is 4.1.3
- **Alternatives Considered:** 3.5.x, 4.0.x are oss support ended or about to be ended, 4.2.0 very new version risk dependency friction with third parties
- **Consequences:**
  - *Positive:* Actively supported version with security patches
  - *Trade-offs:* Resources online might used older versions

## ADR 003: Java 21 Virtual Threads instead of Spring WebFlux
- **Context:** The system expects high concurrent throughput under flash checkout traffic. Reactive programming (WebFlux + R2DBC) is often used for high concurrency, but it introduces non-blocking reactive chains, complex stack traces, and limited JPA ecosystem compatibility.
- **Decision:** Use Java 21 Virtual Threads with standard blocking Spring MVC (`spring.threads.virtual.enabled=true`) and standard Spring Data JPA / HikariCP.
- **Alternatives Considered:** Spring WebFlux with R2DBC.
- **Consequences:**
  - *Positive:* Clean imperative code style, standard JPA entity management, full thread-local compatibility, and high thread concurrency without thread pool starvation.
  - *Trade-offs:* Requires careful monitoring of database connection pool sizing (HikariCP) since virtual threads still wait on database socket connections.

## ADR 004: Atomic Conditional SQL Over Naive JPA Read-Modify-Write
- **Context:** In a 50-thread Testcontainers PostgreSQL 16 test for 10 units (`MILK-1L`), plain JPA read-modify-write (`NONE`) oversold catastrophically: `50/50` succeeded, `0` failed, `available_qty` ended at `6`, and `reserved_qty` ended at `4` (46 lost updates).
- **Decision:** Use a single atomic conditional SQL `UPDATE ... WHERE available_qty >= :quantity` (`AtomicSqlReservationStrategy`), sorting cart SKUs ascending and mapping 0-row updates on existing SKUs to HTTP `409 Conflict`.
  - Re-running the same 50-thread test passed cleanly: `10/50` succeeded, `40/50` rejected with `409`, `available_qty = 0`, `reserved_qty = 10`, `0` errors.
- **Alternatives Considered:** DB `CHECK` constraints alone (don't prevent stale overwrites), `SELECT ... FOR UPDATE` (extra round-trip), and `@Version` optimistic locking (deferred to Step 62 for retry benchmarking).
- **Consequences:**
  - *Positive:* Zero overselling and zero lost updates in one SQL round-trip per SKU.
  - *Trade-offs:* Native `@Modifying` bypasses Hibernate `@Version` (handled manually via `version = version + 1`), and multi-instance flash bursts still contend on DB row locks until Redisson is added in Phase 3.

---
