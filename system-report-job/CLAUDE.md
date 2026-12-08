# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

Dynamic Quartz job/trigger management service — a Clean Architecture rewrite of the legacy
`system-report-job` module (`vn.tiger:microservice-java` monorepo, Spring Boot 3.4.5) on
**Spring Boot 4.1 / Java 21**. Users create a `Task` (schedule) that references a `JobDefinition`
("what to run", dispatched by `jobType` through a `JobAction` registry — e.g. an outbound HTTP
call or in-process logic); Quartz fires the trigger and the configured action executes.

Design docs (repo root, one level above this module):
- `docs/superpowers/specs/2026-08-09-system-report-job-v2-design.md` — full design spec (Vietnamese)
- `docs/superpowers/plans/2026-08-10-system-report-job-implementation.md` — implementation plan

## Commands

Run from the `system-report-job/` directory (or pass `-f system-report-job/pom.xml` from the repo root).

```bash
# Start Postgres for local dev
docker run -d --name system-report-job-db -e POSTGRES_DB=db_system_report_job \
  -e POSTGRES_PASSWORD=root -p 5432:5432 postgres:16-alpine

mvn spring-boot:run                    # Swagger UI: http://localhost:8080/system-report-job/swagger-ui.html
mvn test                               # full test suite — Docker must be running (Testcontainers)
mvn test -Dtest=JobDefinitionServiceTest                  # single test class
mvn test -Dtest=JobDefinitionServiceTest#createSavesNewJobDefinition  # single test method
mvn spotless:apply                     # auto-format (palantir-java-format); runs automatically on `compile`
mvn spotless:check                     # verify formatting without modifying files
```

There's no separate lint step — `spotless:check` (bound to the `compile` phase) is the formatting
gate; `mvn test`/`mvn package` will fail the build on unformatted code.

Unit tests (`usecase/service/*`) run with plain Mockito, no Spring context. Everything under
`infrastructure/persistence`, `infrastructure/scheduler`, and the `e2e` package spins up
Testcontainers PostgreSQL, so those require Docker locally and in CI.

## Architecture

Clean Architecture, three layers, one-directional dependency rule:
`infrastructure → usecase → domain`. **`domain/` must never import Spring, JPA, or Quartz types** —
it's plain Java records/enums. Package root: `com.system.reportjob`.

- **`domain/model`** — `ScheduledTask` (the "when"), `JobDefinition` (the "what", `jobType` +
  `expression` JSON), `TriggerDefinition` (sealed interface: `Cron` / `Simple` / `CalendarInterval`
  / `DailyTimeInterval` — a Java 21 `switch` over this is exhaustive at compile time), `TriggerState`,
  `TaskExecutionRecord`, `TaskDetail` (read-model joining task + definition + live trigger state),
  `PageResult<T>`. Validation lives in compact constructors, not Bean Validation.
- **`domain/exception`** — `ErrorCode` enum (stable `SRJ-xxx` codes + i18n message keys) and
  `BusinessException`. `GlobalExceptionHandler` (`infrastructure/common`) maps `ErrorCode` →
  `HttpStatus` via `statusFor(ErrorCode)` — **new error codes must be added to that `switch` too**
  (it's exhaustive, so the compiler enforces it).
- **`usecase/ports/in`** — the four driving-adapter contracts: `TaskManagementUseCase`,
  `JobDefinitionUseCase`, `TaskHistoryQueryUseCase`, and `ExecuteScheduledJobUseCase` (the one
  Quartz itself calls back into — see below).
- **`usecase/ports/out`** — driven-adapter contracts implemented by infrastructure:
  `TaskRepositoryPort`, `JobDefinitionRepositoryPort`, `TaskExecutionHistoryRepositoryPort`,
  `SchedulerGatewayPort`, `JobActionExecutorPort`.
- **`usecase/service`** — one implementation per in-port: `TaskOrchestrator`, `JobDefinitionService`,
  `TaskHistoryQueryService`, `JobExecutionOrchestrator`. `JobExecutionOrchestrator` is deliberately
  separate from `TaskOrchestrator` (task lifecycle vs. "Quartz just fired, go execute").
- **`infrastructure/scheduler`** — `ScheduledJobExecutor` is the **only** `org.quartz.Job`
  implementation in the system; every trigger points at it, with `taskId` in the `JobDataMap`. It
  calls straight into `ExecuteScheduledJobUseCase` — it must never load repositories or the
  `JobAction` registry directly, even though Quartz is "calling back into" application code.
  `QuartzSchedulerGatewayAdapter` implements `SchedulerGatewayPort`. `QuartzTriggerFactory` turns a
  `TriggerDefinition` into an `org.quartz.Trigger` via exhaustive `switch` pattern matching.
  `QuartzJobListener`/`QuartzJobTriggerListener` are global listeners that persist
  `TaskExecutionHistory` via the port (not JPA directly).
- **`infrastructure/jobactions`** — Strategy pattern keyed by `jobType`. `JobActionRegistry`
  implements `JobActionExecutorPort`, injects `List<JobAction>`, and dispatches via
  `JobAction.matches(jobType)`. `HttpCallJobAction` (`jobType = "HTTP_CALL"`) parses
  `JobDefinition.expression()` as JSON and calls out via `RestClient` on a virtual-thread executor
  (`VirtualThreadConfig`) with explicit connect/read timeouts (`app.http-client.*` in
  `application.yml`) so a slow downstream can't pin a Quartz worker thread. Adding a new job type
  means adding a new `JobAction` bean — no registry code changes needed.
- **`infrastructure/persistence`** — `entity/` (JPA entities, soft-delete via `is_deleted` +
  `@SQLRestriction` so deleted rows never leak back through reads), `repository/` (Spring Data JPA),
  `adapter/` (one `*RepositoryAdapter implements *RepositoryPort` per aggregate, mapping entity ⇄
  domain record — domain records never touch JPA).
- **`infrastructure/web`** — controllers only call `usecase/ports/in/*`, never a repository or
  Quartz directly; DTO ⇄ domain mapping happens in the controller so domain models never cross the
  HTTP boundary.

## Data & migrations

Postgres via Flyway — **schema changes always go through `src/main/resources/db/migration/`, never
`ddl-auto`** (`spring.jpa.hibernate.ddl-auto` is pinned to `validate`). This includes the Quartz
`QRTZ_*` tables (`V1__create_quartz_tables.sql`): `spring.quartz.jdbc.initialize-schema` is `never`
so Quartz's own auto-init never runs — Flyway is the single source of truth for every table.

**Deploy note for the release carrying V13:** V13 adds `task_execution_history.status` as
`NOT NULL` without a default, so pods still running the previous version (which insert history rows
without `status`) fail their inserts once V13 is applied. Deploy that release with the `Recreate`
strategy (or a single replica), not a rolling update.

## Known deliberate design choices (vs. the legacy module)

These read like they might be bugs/gaps but are intentional — see spec §8 before "fixing" them:

- No reflection-based class loading from DB data (the old `TaskUtil.getClazz(...)`) — job dispatch
  is exclusively through the `JobAction` registry keyed by `jobType`.
- `TriggerTypeEnum.CUSTOM_TRIGGER` from the legacy module was dead code and was intentionally not
  ported; `TriggerDefinition` only models the four trigger kinds that actually work. Add a new
  sealed-interface case if a real custom-trigger need shows up.
- `management.endpoints.web.exposure.include` is deliberately narrow (`health,info,prometheus`),
  not `*`.
- Security: stateless OAuth2 resource server (`infrastructure/security/SecurityConfig`) validating
  ES256 JWTs from vsp-identity-service via JWKS. Authorities = the `perms` claim as-is; `sub` must
  be a UUID and is the actor recorded for audits (`CurrentActor.id/has`). Authorization is by path +
  method, unlisted paths are denied:

  | Permission | Grants |
  |---|---|
  | `job.task.view` | `GET /api/tasks/**`, `GET /api/task-history/**` |
  | `job.task.operate` | start, trigger-now, pause, resume |
  | `job.task.manage` | create / delete task |
  | `job.task.manage` (additions) | also `PUT /api/tasks/{id}` and `POST /api/tasks/schedule-preview`; `GET /api/job-definitions/**` for `job.task.manage` or `job.definition.manage` (`expression` is null without `job.definition.manage`); `POST /api/tasks` with `newJobDefinition` additionally requires `job.definition.manage` |
  | `job.definition.manage` | job-definition write APIs; also reveals `jobDefinition.expression` in task detail (hidden = null otherwise) |
  | `job.pgp_key.view` / `job.pgp_key.manage` | company PGP key config read / write |

  `app.security.enabled=false` (env `APP_SECURITY_ENABLED`) disables auth: every caller gets every
  `job.*` permission and actor `00000000-0000-0000-0000-000000000000`. It is only accepted with
  profile `local` or `dev` — startup fails otherwise. Swagger/OpenAPI endpoints are open only on those profiles.

## Execution history

Each Quartz fire writes a `TaskExecutionRecord` row (`QuartzJobListener`): inserted as `RUNNING`,
then completed to `SUCCEEDED` / `SKIPPED` / `FAILED` / `ABANDONED` (`ExecutionStatus`) with
`triggerSource` (`SCHEDULED` / `MANUAL`) and `triggeredBy` (actor UUID for manual runs). A
`JobAction` returns a `JobResult` (`succeeded(summary)` or `skipped(reason)`); its message and
summary land in `message` / `resultSummary`, and failures fill `errorType` / `errorDetail`.
`AbandonedRunSweeper` (Quartz SchedulerListener + `@Scheduled`) marks `RUNNING` rows left by a dead
node or crash as `ABANDONED`. Read API: `GET /api/task-history/search` (filters `taskId`, `taskName`,
`status`, `triggerSource`, ISO-8601 `from`/`to`) and `GET /api/task-history/{id}` (404 `execution.not_found`).
Ops screen: `GET /api/tasks/search` (`keyword`, `state`) and `GET /api/tasks/{id}` return
`TaskOverviewResponse` (trigger config, Quartz state, previous/next fire time, paused by/at, last run).

- **HTTP_CALL errors never carry response bodies or URL path/query.** `HttpCallJobAction` rethrows
  `RestClientResponseException` as `HttpCallFailedException("HTTP <status> từ <host>")` and other
  `RestClientException`s as `"Lỗi gọi HTTP tới <host>: <ExceptionClass>"`, **without the cause** —
  Spring's exceptions embed the body / full URL, and `errorDetail` (stack trace) is served to every
  `job.task.view` user and logged by Quartz. Keep it that way when touching job actions.
- `message` of a `FAILED` row is the root cause's message (its simple class name when null), not
  Quartz's "Job threw an unhandled exception" wrapper.
- `instanceId` comes from `RunInstanceId`: the Quartz instance id when clustered; when not clustered
  (Quartz says `NON_CLUSTERED` for every process) the host name (`HOSTNAME`, else
  `InetAddress.getLocalHost()`). The startup sweep abandons only rows of that id, so a new pod in a
  rolling update never abandons an old pod's live run; runs of a pod that vanished are caught by the
  periodic `app.history.abandon-after` sweep.

## Logging and trace id

`logback-spring.xml` follows `devops/standards` (text locally/tests; logstash JSON to stdout with profile
`container`, which the Dockerfile adds; no log files). Messages are masked in both (`MaskingMessageConverter` /
`MaskingJsonMembersCustomizer`). Every HTTP request gets a trace id (`TraceIdFilter`): response header `X-Trace-Id`,
MDC `traceId`, one `http.access` line. Each Quartz fire puts its own `traceId` in MDC (stored as the history row's
`requestId`); a trigger-now run reuses the trace id of the API request that triggered it (`JobDataKeys.TRACE_ID`).

## Quartz writes and transactions

The job store is Spring's `LocalDataSourceJobStore` (a `JobStoreCMT`), so Quartz's `TRIGGER_ACCESS`
row lock (`SELECT … FOR UPDATE` on `QRTZ_LOCKS`) only lasts until commit when the call runs inside a
Spring transaction. `QuartzSchedulerGatewayAdapter`'s write methods are therefore `@Transactional`, and
`acquireTriggersWithinLock: true` makes the scheduler thread wait for that commit instead of sleeping
for `idleWaitTime`. Without both, a pause racing a fire is silently lost, or trigger-now fires up to
30s late (`QuartzSchedulerGatewayAdapterTest.pauseHoldsTriggerAccessLockUntilCommit` /
`triggerNowFiresPromptly`). **Never wrap callers of the adapter (use cases, controllers) in a
transaction:** the adapter would join it and hold the lock through the JPA work, stalling every
node's scheduler. Quartz and JPA writes commit separately on purpose.

## Running locally for the console

```bash
SERVER_PORT=8089 APP_SECURITY_ENABLED=false mvn spring-boot:run -Dspring-boot.run.profiles=local
```

Regenerate the OpenAPI JSON the frontend builds its client from (opt-in, needs Docker):

```bash
mvn test -Dtest=OpenApiDocumentationTest -Dopenapi.dump=$PWD/../docs/superpowers/specs/job-api-docs.json
```

## Timezones, `startAt` and task edits

- `timezoneId` blank = UTC. CRON and CALENDAR_INTERVAL honour it. DAILY_TIME_INTERVAL always runs in
  the server/JVM zone (Quartz 2.5.2 has no API for another), so create / update / `schedule-preview`
  reject (400) any other zone. `startAt` (local date-time in `timezoneId`) applies to SIMPLE and
  CALENDAR_INTERVAL.
- A `startAt` already in the past is rolled forward by `QuartzTriggerFactory` (preview and real trigger) to the
  first aligned instant >= now: CALENDAR_INTERVAL by whole `intervalInDays` steps in the task zone (time of day
  kept across DST), SIMPLE by whole `intervalInSeconds` steps with a finite `repeatCount` reduced by the skipped
  steps. Without it Quartz previews past dates and CALENDAR_INTERVAL's SMART misfire (FIRE_ONCE_NOW) runs the job
  immediately on every schedule edit / Start. A finite SIMPLE with no runs left previews empty, and create / update
  reject any schedule whose preview is empty (400 "Lịch không còn lần chạy nào") before writing.
- An invalid stored `timezoneId` is only rejected on write paths (create / update / preview); `ScheduledTask` itself
  accepts it so a legacy bad row stays readable and listable.
- `PUT /api/tasks/{id}` rebuilds the Quartz trigger only when trigger fields or timezone change; a
  PAUSED task stays PAUSED. A priority-only edit takes effect on the next schedule change or start.
  A task whose trigger already completed reads state NONE and is not re-armed by an edit — use Start.

**Deploy note for the release carrying V15:** (a) existing DAILY_TIME_INTERVAL / CALENDAR_INTERVAL
tasks with a non-blank `timezoneId` change their run time when their schedule is edited or they are
started again; (b) `ScheduledTask` now rejects an invalid `timezoneId`, so before deploying run
`SELECT id, name, timezone_id FROM tasks WHERE timezone_id IS NOT NULL AND is_deleted = false` and
fix any value that is not a valid `java.time.ZoneId` (one bad row would break task listing).
(Later amended: the constructor check was removed, so a bad row no longer breaks listing — but it still cannot be started or
rescheduled until fixed, so run the query anyway.)

**Deploy note — DAILY_TIME_INTERVAL follows the JVM/container zone:** changing the container `TZ` /
`user.timezone` shifts the run time of every DAILY_TIME_INTERVAL task.
