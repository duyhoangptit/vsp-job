# Màn vận hành job trên Platform Console — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Admin vận hành xem, tạm dừng, tiếp tục, chạy ngay task và xem lịch sử + kết quả chi tiết từng lần chạy trên console; service job tự xác thực JWT identity và kiểm quyền `job.*`.

**Architecture:** Backend `system-report-job` (Clean Architecture: `domain` ← `usecase` ← `infrastructure`/`presentation`) thêm resource server JWT, mở rộng `task_execution_history` thành bản ghi vòng đời một lần chạy, `JobAction` trả `JobResult`, thêm API đọc. Frontend thêm package `@vsp/api-job` (openapi-fetch, sinh từ `/v3/api-docs`) và module console `job` theo mẫu module `file`.

**Tech Stack:** Java 21, Spring Boot 4.1, Quartz (JDBC, cluster), Spring Batch, JPA + Flyway, Testcontainers PG16, spotless (palantir). React 19, Mantine, TanStack Query, react-router 7, openapi-fetch, vitest + testing-library.

**Spec:** `docs/superpowers/specs/2026-12-03-job-operations-console-design.md`

**Repo:** Task 1–7 trong `vsp-job-quartz/system-report-job` (lệnh chạy từ thư mục này). Task 8–11 trong `vsp-frontend`. Package Java gốc: `com.system.reportjob` (CLAUDE.md của service ghi sai là `com.corebanking...`).

## Global Constraints

- Không đổi đường dẫn, method, định dạng `ApiResponse{success,status,message,data}` của API hiện có; chỉ thêm trường, thêm endpoint.
- `domain/` không import Spring/JPA/Quartz. Controller chỉ gọi `usecase/ports/in`.
- Schema chỉ đổi qua Flyway (`src/main/resources/db/migration`), `ddl-auto=validate`.
- JWT: ES256, JWKS `${APP_JWKS_URI:http://localhost:8081/t/ticket-staff/.well-known/jwks.json}`, kiểm `iss` khi `${APP_JWT_ISSUER:}` khác rỗng; authorities = claim `perms`; `sub` phải là UUID.
- Quyền: `job.task.view`, `job.task.operate`, `job.task.manage`, `job.definition.manage`, `job.pgp_key.view`, `job.pgp_key.manage` (đã seed ở identity, không sửa identity).
- `app.security.enabled=false` chỉ hợp lệ với profile `local` hoặc `dev`; khi tắt, người thao tác là `00000000-0000-0000-0000-000000000000` và có mọi quyền `job.*`.
- Không lưu, không log body phản hồi HTTP của job. `expression` của job definition chỉ trả cho người có `job.definition.manage`.
- `error_detail` cắt tối đa 16 KiB. Dòng `RUNNING` quá `app.history.abandon-after` (mặc định `6h`) thành `ABANDONED`; job dọn chạy mỗi 15 phút.
- Không yêu cầu step-up cho thao tác vận hành.
- Frontend: chữ hiển thị tiếng Việt; `apis.job` production `/svc/job`; dev proxy `http://localhost:8089` (`VSP_JOB_URL`), chạy service job local với `SERVER_PORT=8089` (8080 là notification).
- Mỗi task kết thúc bằng `mvn -q spotless:apply test` (backend, cần Docker) hoặc `pnpm -F <pkg> test typecheck lint` (frontend) xanh rồi commit.

## Review Focus

1. Pod chết khi job đang chạy → lần chạy không được kẹt `RUNNING` mãi (test ở Task 4: `abandonsRunningRowsOfThisInstanceOnStartup`, `abandonsRowsRunningLongerThanCutoff`).
2. Task chưa từng chạy / chưa lên lịch (`state=NONE`, `nextFireTime=null`, `lastRun=null`) → console hiện "—", không lỗi (Task 9: `hien_gach_ngang_khi_task_chua_chay`).
3. Người chỉ có `job.task.view`/`operate` gọi chi tiết task → `expression` là null dù definition có header token (Task 6: `detailHidesExpressionWithoutDefinitionManage`).
4. Stack trace rất dài có ký tự tiếng Việt → cắt ≤ 16 KiB, không vỡ ký tự (Task 4: `ErrorDetailsTest.truncatesToSixteenKibWithoutSplittingCodePoint`).
5. Bấm "Tạm dừng"/"Chạy ngay" bị 403 hoặc 409 (task chưa lên lịch) → hiện thông báo lỗi, trạng thái trên bảng không đổi (Task 9: `loi_thao_tac_hien_thong_bao_va_giu_trang_thai`).

---

### Task 1: Xác thực JWT và phân quyền theo endpoint

**Files:**
- Modify: `pom.xml` (thêm `spring-boot-starter-oauth2-resource-server`, test: `spring-security-test`)
- Create: `src/main/java/com/system/reportjob/infrastructure/security/{SecurityConfig.java, JobPermissions.java, SecurityProperties.java, CurrentActor.java}`
- Modify: `src/main/resources/application.yml` (khối `app.security`, `spring.security.oauth2.resourceserver.jwt.jwk-set-uri`)
- Modify: 4 controller test hiện có (`TaskControllerTest`, `JobDefinitionControllerTest`, `TaskHistoryControllerTest`, `CompanyPgpKeyConfigControllerTest`): thêm `@AutoConfigureMockMvc(addFilters = false)` (bảo mật được test riêng ở `SecurityConfigTest`)
- Test: `src/test/java/com/system/reportjob/infrastructure/security/{SecurityConfigTest.java, SecurityDisabledGuardTest.java}`

**Interfaces:**
- Produces: `JobPermissions` hằng chuỗi `TASK_VIEW`, `TASK_OPERATE`, `TASK_MANAGE`, `DEFINITION_MANAGE`, `PGP_KEY_VIEW`, `PGP_KEY_MANAGE`, `ALL` (Set). `CurrentActor.id(Authentication) -> UUID` (UUID của `sub`; khi bảo mật tắt trả UUID toàn số 0). `CurrentActor.has(Authentication, String perm) -> boolean`.

- [ ] **Step 1: Viết test `SecurityConfigTest`** (`@WebMvcTest` cho cả 4 controller, `@Import({SecurityConfig.class, GlobalExceptionHandler.class})`, mock các use case, dùng `SecurityMockMvcRequestPostProcessors.jwt()` với `jwt.subject(UUID)` và `authorities(new SimpleGrantedAuthority(...))`). Bảng case (method, path, quyền đưa vào, status mong đợi):

```java
static Stream<Arguments> matrix() { return Stream.of(
    arguments(GET,  "/api/tasks/search",                 TASK_VIEW,          200),
    arguments(GET,  "/api/tasks/search",                 null,               403),
    arguments(GET,  "/api/task-history/search",          TASK_VIEW,          200),
    arguments(POST, "/api/tasks/trigger-now/" + ID,      TASK_OPERATE,       200),
    arguments(POST, "/api/tasks/trigger-now/" + ID,      TASK_VIEW,          403),
    arguments(PUT,  "/api/tasks/pause/" + ID,            TASK_OPERATE,       200),
    arguments(PUT,  "/api/tasks/resume/" + ID,           TASK_OPERATE,       200),
    arguments(POST, "/api/tasks/start/" + ID,            TASK_OPERATE,       200),
    arguments(DELETE,"/api/tasks/" + ID,                 TASK_OPERATE,       403),
    arguments(DELETE,"/api/tasks/" + ID,                 TASK_MANAGE,        200),
    arguments(DELETE,"/api/job-definitions/" + ID,       TASK_MANAGE,        403),
    arguments(DELETE,"/api/job-definitions/" + ID,       DEFINITION_MANAGE,  200),
    arguments(GET,  "/api/company-pgp-key-configs",      PGP_KEY_VIEW,       200),
    arguments(DELETE,"/api/company-pgp-key-configs/ABC", PGP_KEY_VIEW,       403)); }
```
Thêm: `noTokenReturns401WithApiResponseBody` (`$.success=false`, `$.status=401`), `forbiddenBodyIs403ApiResponse`, `nonUuidSubjectReturns401`, `unknownPathIsDenied` (`GET /api/whatever` với mọi quyền → 403), `actuatorHealthIsPublic`, `apiDocsDeniedOutsideLocalProfile` (profile `test`: `GET /v3/api-docs` không token → 401/403; profile `local` → không bị chặn bởi security).

- [ ] **Step 2: Chạy, xác nhận fail** — `mvn -q test -Dtest=SecurityConfigTest` → lỗi biên dịch (thiếu `SecurityConfig`).

- [ ] **Step 3: Cài `SecurityConfig`** theo mẫu `vsp-file-platform/src/main/java/com/vsp/file/shared/security/SecurityConfig.java`: một chain cho mọi request, stateless, csrf/basic/form tắt; bảng quyền đúng spec 4.1 (GET `/api/tasks/**`, `/api/task-history/**` → view; `POST /api/tasks/start/*`, `/api/tasks/trigger-now/*`, `PUT /api/tasks/pause/*`, `/api/tasks/resume/*` → operate; `POST /api/tasks`, `DELETE /api/tasks/*` → manage; `POST/PUT/DELETE /api/job-definitions/**` → definition.manage; GET `/api/company-pgp-key-configs/**` → pgp_key.view, ghi → pgp_key.manage; `/actuator/health/**`, `/actuator/info`, `/actuator/prometheus` permitAll; `/v3/api-docs/**`, `/swagger-ui/**`, `/swagger-ui.html` permitAll chỉ khi profile `local`/`dev`; còn lại `denyAll`). Entry point / access denied ghi JSON `ApiResponse.error(401|403, "Thiếu hoặc sai access token" | "Không có quyền truy cập")`. Converter `perms` + bắt buộc `sub` UUID như file-platform. `InMemoryUserDetailsManager` rỗng.

- [ ] **Step 4: Chạy lại** — `mvn -q test -Dtest=SecurityConfigTest` → PASS.

- [ ] **Step 5: Test công tắc tắt bảo mật** — `SecurityDisabledGuardTest`: `ApplicationContextRunner`/`@SpringBootTest` với `app.security.enabled=false` + profile `test` → context fail với thông điệp chứa `only allowed with profile local or dev`; với profile `local` → `GET /api/tasks/search` không token trả 200 và `CurrentActor.id` = UUID 0. Cài nhánh tắt như file-platform (anonymous principal mang `JobPermissions.ALL`, log WARN).

- [ ] **Step 6: Chạy toàn bộ** — `mvn -q spotless:apply test` → xanh (4 controller test cũ vẫn xanh nhờ `addFilters = false`).

- [ ] **Step 7: Commit** — `git commit -m "feat(report-job): xác thực JWT identity và phân quyền job.* theo endpoint"`

---

### Task 2: Mở rộng lịch sử chạy (schema, domain, persistence)

**Files:**
- Create: `src/main/resources/db/migration/V13__task_execution_result.sql`
- Create: `src/main/java/com/system/reportjob/domain/model/{ExecutionStatus.java, TriggerSource.java, HistoryQuery.java}`
- Modify: `domain/model/TaskExecutionRecord.java`, `infrastructure/persistence/entity/TaskExecutionHistoryEntity.java`, `infrastructure/persistence/repository/TaskExecutionHistoryJpaRepository.java`, `infrastructure/persistence/adapter/TaskExecutionHistoryRepositoryAdapter.java`, `usecase/ports/out/TaskExecutionHistoryRepositoryPort.java`
- Test: `TaskExecutionHistoryRepositoryAdapterTest.java`, `FlywayMigrationTest.java`

**Interfaces:**
- Produces:
  - `enum ExecutionStatus { RUNNING, SUCCEEDED, FAILED, SKIPPED, ABANDONED }`, `enum TriggerSource { SCHEDULED, MANUAL }`.
  - `record TaskExecutionRecord(UUID id, UUID taskId, String taskName, Instant startTime, Instant endTime, ExecutionStatus status, TriggerSource triggerSource, UUID triggeredBy, String requestId, String instanceId, String message, Map<String,Object> resultSummary, String errorType, String errorDetail)`; giữ constructor 6 tham số cũ `(id, taskId, taskName, startTime, endTime, exceptionMessage)` suy `status` = `exceptionMessage==null ? SUCCEEDED : FAILED`, `triggerSource=SCHEDULED`, còn lại null. `Long durationMs()` (null khi thiếu `endTime`).
  - `record HistoryQuery(UUID taskId, String taskName, ExecutionStatus status, TriggerSource triggerSource, Instant from, Instant to)` (mọi trường có thể null).
  - Port: `TaskExecutionRecord save(TaskExecutionRecord)` (giữ), `void finish(UUID id, ExecutionStatus status, Instant endTime, String message, Map<String,Object> resultSummary, String errorType, String errorDetail)`, `Optional<TaskExecutionRecord> findById(UUID id)`, `PageResult<TaskExecutionRecord> search(HistoryQuery query, Pageable pageable)`, `Map<UUID, TaskExecutionRecord> latestByTaskIds(Collection<UUID> taskIds)`, `int abandonRunning(String instanceId, Instant at)`, `int abandonRunningStartedBefore(Instant cutoff, Instant at)`. Giữ `search(String taskName, Pageable)` cũ bằng cách ủy quyền sang `search(new HistoryQuery(null, taskName, ...))`.

- [ ] **Step 1: Viết test migration** trong `FlywayMigrationTest`: chèn 2 dòng `task_execution_history` theo V4 (một có `exception_message`), chạy tới V13, assert dòng có lỗi `status='FAILED'`, dòng kia `'SUCCEEDED'`, cả hai `trigger_source='SCHEDULED'`; insert `status='BOGUS'` → vi phạm CHECK.
- [ ] **Step 2: Viết test adapter** (`TaskExecutionHistoryRepositoryAdapterTest`, Testcontainers): `saveRunningThenFinishPersistsAllFields` (summary `{"httpStatus":200}` đọc lại bằng `Map`), `searchFiltersByTaskStatusSourceAndRange` (5 dòng, mỗi bộ lọc loại đúng dòng; sắp xếp mặc định `startTime` giảm dần khi `pageable` không có sort), `latestByTaskIdsReturnsNewestPerTask`, `abandonRunningOnlyTouchesGivenInstance`, `abandonRunningStartedBeforeOnlyTouchesOldRows` (cả hai đặt `end_time=at`, `exception_message` = `"Bị bỏ dở: pod dừng giữa chừng"` / `"Bị bỏ dở: quá thời gian"`).
- [ ] **Step 3: Chạy, xác nhận fail.** `mvn -q test -Dtest='FlywayMigrationTest,TaskExecutionHistoryRepositoryAdapterTest'`
- [ ] **Step 4: Viết `V13__task_execution_result.sql`**: thêm cột đúng bảng spec 4.2 (`status varchar(20)` thêm nullable → `UPDATE` backfill → `SET NOT NULL`; `CONSTRAINT ck_task_execution_history_status CHECK (status IN ('RUNNING','SUCCEEDED','FAILED','SKIPPED','ABANDONED'))`; `trigger_source varchar(20) NOT NULL DEFAULT 'SCHEDULED'` + CHECK `('SCHEDULED','MANUAL')`; `triggered_by uuid`, `request_id varchar(64)`, `instance_id varchar(200)`, `result_summary jsonb`, `error_type varchar(255)`, `error_detail text`); chỉ mục `idx_teh_task_start (task_id, start_time DESC)`, `idx_teh_status_start (status, start_time DESC)`, `idx_teh_start (start_time DESC)`.
- [ ] **Step 5: Cài domain + entity + adapter.** `result_summary` map bằng `@JdbcTypeCode(SqlTypes.JSON)`. Lọc động bằng `JpaSpecificationExecutor` trên `TaskExecutionHistoryJpaRepository`. `finish`/`abandon*` là `@Modifying` JPQL UPDATE có điều kiện `status = RUNNING`.
- [ ] **Step 6: Chạy lại** → PASS; `mvn -q spotless:apply test` xanh.
- [ ] **Step 7: Commit** — `feat(report-job): lịch sử chạy có trạng thái, nguồn chạy, kết quả và chi tiết lỗi`

---

### Task 3: `JobResult` — action trả kết quả

**Files:**
- Create: `domain/model/JobResult.java`; `infrastructure/jobactions/batch/BatchSummaries.java`
- Modify: `infrastructure/jobactions/JobAction.java`, `JobActionRegistry.java`, `usecase/ports/out/JobActionExecutorPort.java`, `usecase/ports/in/ExecuteScheduledJobUseCase.java`, `usecase/service/JobExecutionOrchestrator.java`, `infrastructure/scheduler/ScheduledJobExecutor.java`, `batch/httpbatch/HttpCallJobAction.java`, `batch/eod/BankingEodJobAction.java`, `batch/payroll/PayrollJobAction.java`, `batch/users/SpringBatchJobAction.java`, `batch/sample/EchoInProcessJobAction.java`
- Test: `HttpCallJobActionTest`, `PayrollJobActionTest`, `SpringBatchJobActionTest`, `JobActionRegistryTest`, `JobExecutionOrchestratorTest`, `EchoInProcessJobActionTest`, new `BatchSummariesTest`

**Interfaces:**
- Produces: `record JobResult(Outcome outcome, String message, Map<String,Object> summary)` với `enum Outcome { SUCCEEDED, SKIPPED }`, factory `JobResult.succeeded(Map<String,Object> summary)`, `JobResult.skipped(String message)`; `summary` không null (map rỗng). `JobAction.execute(JobDefinition) -> JobResult`; `JobActionExecutorPort.execute(...) -> JobResult`; `ExecuteScheduledJobUseCase.execute(UUID taskId) -> JobResult`. `ScheduledJobExecutor` gọi `context.setResult(result)`. `BatchSummaries.of(JobExecution) -> Map<String,Object>` với khoá `batchJobExecutionId`, `exitStatus`, `steps` (List of Map `name,status,readCount,writeCount,skipCount,commitCount,rollbackCount`).

- [ ] **Step 1: Viết/sửa test.**
  - `HttpCallJobActionTest.summaryHasStatusMethodHostAndBytesButNoBody`: server giả trả 200 body `{"secret":"x"}` cho `https://api.example.vn/path?q=1` → `summary == {httpStatus=200, method=GET, host=api.example.vn, responseBytes=14}`, không khoá nào chứa `"secret"`; `nonSuccessStatusThrows` (500 → ném exception).
  - `PayrollJobActionTest.notPayDayReturnsSkippedWithReason`: `outcome=SKIPPED`, `message` chứa ngày hôm nay và ngày trả lương đích.
  - `BatchSummariesTest.mapsStepCounts`: `JobExecution` dựng tay 2 step → đúng số đếm.
  - `SpringBatchJobActionTest`, `BankingEod…` (nếu có test): `summary.exitStatus == "COMPLETED"`, `steps` không rỗng.
  - `JobExecutionOrchestratorTest.returnsResultOfAction`.
- [ ] **Step 2: Chạy, xác nhận fail.**
- [ ] **Step 3: Cài.** `HttpCallJobAction.callHttp` dùng `.retrieve().toEntity(byte[].class)` để lấy status + độ dài, `host` từ `URI.getHost()`; bỏ log body, log `"HTTP_CALL job {} status={} bytes={}"`. Batch action: lấy `JobExecution` từ `jobOperator.start(...)` (đã có) → `BatchSummaries.of`. Payroll ngày khác → `JobResult.skipped("Hôm nay %s chưa phải ngày trả lương (đích %s)")`. Echo → `JobResult.succeeded(Map.of())`.
- [ ] **Step 4: Chạy lại** `mvn -q spotless:apply test` → xanh.
- [ ] **Step 5: Commit** — `feat(report-job): JobAction trả JobResult (tóm tắt HTTP/batch, SKIPPED)`

---

### Task 4: Vòng đời lần chạy, chạy ngay có người bấm, dọn lần chạy bỏ dở

**Files:**
- Create: `shared/common/ErrorDetails.java`; `infrastructure/scheduler/AbandonedRunSweeper.java`
- Modify: `infrastructure/scheduler/listeners/QuartzJobListener.java`, `usecase/ports/out/SchedulerGatewayPort.java`, `infrastructure/scheduler/QuartzSchedulerGatewayAdapter.java`, `usecase/ports/in/TaskManagementUseCase.java`, `usecase/service/TaskOrchestrator.java`, `application.yml` (`app.history.abandon-after: 6h`, `app.history.sweep-interval: 15m`)
- Test: `QuartzJobListenerTest`, `QuartzSchedulerGatewayAdapterTest`, `TaskOrchestratorTest`, new `ErrorDetailsTest`, new `AbandonedRunSweeperTest`

**Interfaces:**
- Consumes: Task 2 port (`save`, `finish`, `abandonRunning`, `abandonRunningStartedBefore`), Task 3 `JobResult` qua `context.getResult()`.
- Produces: `SchedulerGatewayPort.triggerNow(UUID taskId, UUID actorId)` (thay chữ ký cũ); `TaskManagementUseCase.triggerNow(UUID taskId, UUID actorId)`. Hằng `JobDataKeys.TRIGGER_SOURCE = "triggerSource"`, `JobDataKeys.TRIGGERED_BY = "triggeredBy"` (trong `infrastructure/scheduler`). `ErrorDetails.rootCause(Throwable) -> Throwable`, `ErrorDetails.stackTrace(Throwable, int maxBytes) -> String`.

- [ ] **Step 1: Viết test.**
  - `ErrorDetailsTest.truncatesToSixteenKibWithoutSplittingCodePoint`: exception thông điệp lặp "Lỗi kết nối đường truyền" tới > 20 KiB → kết quả `getBytes(UTF_8).length <= 16384`, giải mã lại không có `U+FFFD`; `rootCauseIsDeepest`.
  - `QuartzJobListenerTest` (Testcontainers, đã có): `scheduledRunRecordsRunningThenSucceededWithSummary` (job ECHO: trong lúc chạy có dòng `RUNNING`; sau đó `SUCCEEDED`, `triggerSource=SCHEDULED`, `requestId` khác null, `instanceId` = `scheduler.getSchedulerInstanceId()`), `failedRunRecordsErrorTypeAndDetail` (action ném `IllegalStateException(cause=ConnectException)` → `FAILED`, `errorType="java.net.ConnectException"`, `errorDetail` chứa `"ConnectException"`), `skippedResultRecordsSkipped`.
  - `QuartzSchedulerGatewayAdapterTest.triggerNowPutsManualSourceAndActor`: `JobDataMap` của trigger một lần có `triggerSource=MANUAL`, `triggeredBy=<actor>`.
  - `TaskOrchestratorTest.triggerNowPassesActor`.
  - `AbandonedRunSweeperTest`: `abandonsRunningRowsOfThisInstanceOnStartup` (gọi `onApplicationReady` → `abandonRunning(instanceId, now)`), `abandonsRowsRunningLongerThanCutoff` (`sweep()` → `abandonRunningStartedBefore(now - 6h, now)`; dùng `Clock` cố định).
- [ ] **Step 2: Chạy, xác nhận fail.**
- [ ] **Step 3: Cài.** Listener: `jobToBeExecuted` save dòng `RUNNING` (id mới, `startTime`=`clock.instant()`, `triggerSource`/`triggeredBy` từ `context.getTrigger().getJobDataMap()`, mặc định `SCHEDULED`/null; `requestId` từ MDC; `instanceId`), để id vào `context.put("historyId", id)`. `jobWasExecuted`: không exception → `finish(id, result.outcome()==SKIPPED ? SKIPPED : SUCCEEDED, now, result.message(), result.summary(), null, null)`; có exception → `finish(id, FAILED, now, jobException.getMessage(), null, rootCause.getClass().getName(), ErrorDetails.stackTrace(jobException, 16384))`. Lỗi ghi lịch sử chỉ log ERROR. `AbandonedRunSweeper`: `@EventListener(ApplicationReadyEvent)` + `@Scheduled(fixedDelayString = "${app.history.sweep-interval:15m}")`; bật `@EnableScheduling` nếu chưa có.
- [ ] **Step 4: Chạy lại** `mvn -q spotless:apply test` → xanh (kể cả `e2e`).
- [ ] **Step 5: Commit** — `feat(report-job): ghi vòng đời lần chạy, người bấm chạy ngay, dọn lần chạy bỏ dở`

---

### Task 5: Read model task (trạng thái, giờ chạy, người tạm dừng, lần chạy cuối)

**Files:**
- Create: `src/main/resources/db/migration/V14__task_paused_by.sql` (`ALTER TABLE tasks ADD COLUMN paused_by uuid, ADD COLUMN paused_at timestamptz`); `domain/model/TaskOverview.java`; `domain/model/FireTimes.java`
- Modify: `TaskEntity`, `TaskRepositoryPort` + `TaskRepositoryAdapter`, `SchedulerGatewayPort` + `QuartzSchedulerGatewayAdapter`, `TaskManagementUseCase` + `TaskOrchestrator`
- Test: `TaskOrchestratorTest`, `TaskRepositoryAdapterTest`, `QuartzSchedulerGatewayAdapterTest`

**Interfaces:**
- Consumes: Task 2 `latestByTaskIds`.
- Produces:
  - `record FireTimes(Instant previous, Instant next)`; `SchedulerGatewayPort.getFireTimes(UUID taskId) -> FireTimes` (task chưa lên lịch → cả hai null).
  - `record TaskOverview(ScheduledTask task, JobDefinition definition, TriggerState state, FireTimes fireTimes, UUID pausedBy, Instant pausedAt, TaskExecutionRecord lastRun)`.
  - `TaskManagementUseCase.pause(UUID taskId, UUID actorId)`, `resume(UUID taskId, UUID actorId)` (thay chữ ký cũ; resume xoá `paused_by/at`); `PageResult<TaskOverview> searchOverview(String keyword, TriggerState state, Pageable pageable)`; `TaskOverview getOverview(UUID taskId)`.
  - `record PauseInfo(UUID pausedBy, Instant pausedAt)` (domain/model). `TaskRepositoryPort.markPaused(UUID taskId, UUID actorId, Instant at)`, `clearPaused(UUID taskId)`, `Map<UUID, PauseInfo> pauseInfo(Collection<UUID> taskIds)` (task không tạm dừng vắng mặt trong map). Adapter là nơi duy nhất đọc hai cột.
- [ ] **Step 1: Viết test.** `TaskOrchestratorTest`: `searchOverviewCombinesStateFireTimesAndLastRun`, `searchOverviewFiltersByStateAcrossPages` (25 task, 3 `PAUSED` rải rác, `state=PAUSED`, trang 0 cỡ 10 → đúng 3 task và `totalElements=3`), `pauseRecordsActorAndResumeClearsIt`, `overviewOfUnscheduledTaskHasNoneStateAndNullTimes`. `QuartzSchedulerGatewayAdapterTest.fireTimesOfCronTask` (`next` ≠ null), `fireTimesOfUnscheduledTaskAreNull`.
- [ ] **Step 2: Chạy, xác nhận fail.**
- [ ] **Step 3: Cài.** Không có `state`: phân trang ở DB như `search` hiện tại rồi làm giàu từng dòng. Có `state`: lấy mọi task khớp `keyword` (không phân trang), lọc theo trạng thái Quartz, cắt trang trong bộ nhớ (số task < vài trăm — spec mục 7). `definition` lấy theo lô các `jobDefinitionId`.
- [ ] **Step 4: Chạy lại** → xanh.
- [ ] **Step 5: Commit** — `feat(report-job): read model task cho màn vận hành, ghi người tạm dừng`

---

### Task 6: API web cho màn vận hành + tài liệu

**Files:**
- Create: `presentation/dto/response/{TaskOverviewResponse.java, LastRunResponse.java, TaskExecutionDetailResponse.java}`
- Modify: `presentation/controller/TaskController.java`, `TaskHistoryController.java`, `presentation/dto/response/TaskExecutionHistoryResponse.java`, `TaskDetailResponse.java`, `usecase/ports/in/TaskHistoryQueryUseCase.java` + `TaskHistoryQueryService.java`, `system-report-job/CLAUDE.md`
- Test: `TaskControllerTest`, `TaskHistoryControllerTest`, `TaskHistoryQueryServiceTest`, `OpenApiDocumentationTest`

**Interfaces:**
- Consumes: Task 1 `CurrentActor`, Task 4 `triggerNow(id, actor)`, Task 5 `searchOverview`, `getOverview`, `pause/resume(id, actor)`, Task 2 `HistoryQuery`.
- Produces (JSON trong `data`, frontend Task 8 sinh type từ đây):
  - `GET /api/tasks/search?keyword=&state=&page=&size=` → `PageResponse<TaskOverviewResponse>`. `TaskOverviewResponse`: các trường cũ `id,name,group,jobDefinitionId,description` + `jobType, jobDescription, triggerType, cronExpression, intervalInSeconds, repeatCount, intervalInMinutes, intervalInDays, startingDailyAt, endingDailyAt, timezoneId, calendarName, state, previousFireTime, nextFireTime, pausedBy, pausedAt, lastRun{id,status,startTime,durationMs}`.
  - `GET /api/tasks/{id}` → `TaskDetailResponse{task: TaskOverviewResponse, jobDefinition{id,jobType,expression|null,description}, triggerState}` (`triggerState` giữ cho tương thích).
  - `GET /api/task-history/search?taskId=&taskName=&status=&triggerSource=&from=&to=&page=&size=` → `TaskExecutionHistoryResponse` cũ + `status, triggerSource, triggeredBy, durationMs, message`.
  - `GET /api/task-history/{id}` → `TaskExecutionDetailResponse{id,taskId,taskName,startTime,endTime,durationMs,status,triggerSource,triggeredBy,requestId,instanceId,message,resultSummary,errorType,errorDetail}`; không có → 404 `ErrorCode.EXECUTION_NOT_FOUND` (thêm `"execution.not_found"` và nhánh `statusFor`).
  - `TaskHistoryQueryUseCase.search(HistoryQuery, Pageable)`, `TaskExecutionRecord getById(UUID)`.
- [ ] **Step 1: Viết test controller** (`TaskControllerTest`, `TaskHistoryControllerTest` bỏ `addFilters = false` thêm ở Task 1, `@Import({SecurityConfig.class, GlobalExceptionHandler.class})`, mọi request mang `.with(jwt().jwt(j -> j.subject(ACTOR.toString())).authorities(new SimpleGrantedAuthority(...)))` để controller nhận `Authentication` thật): `searchReturnsOverviewFields` (`$.data.content[0].state`, `.nextFireTime`, `.lastRun.status`), `searchPassesStateFilter`, `detailHidesExpressionWithoutDefinitionManage` (`$.data.jobDefinition.expression` null với `job.task.operate`), `detailShowsExpressionWithDefinitionManage`, `triggerNowPassesActorFromSubject`, `pausePassesActor`, `historySearchPassesAllFilters` (`from`/`to` ISO-8601), `historyDetailReturnsSummaryAndError`, `historyDetailNotFoundReturns404`.
- [ ] **Step 2: Chạy, xác nhận fail.**
- [ ] **Step 3: Cài** controller + DTO + service. `OpenApiDocumentationTest`: thêm assert hai path mới có trong `/v3/api-docs`.
- [ ] **Step 4: Sửa `CLAUDE.md` service:** package gốc `com.system.reportjob`; thay dòng "Auth is out of scope…" bằng mô tả bảo mật (JWT identity, bảng quyền, công tắc local/dev); mục lịch sử chạy (trạng thái, `JobResult`, sweeper); chạy local cho console: `SERVER_PORT=8089 APP_SECURITY_ENABLED=false mvn spring-boot:run -Dspring-boot.run.profiles=local`.
- [ ] **Step 5: Chạy** `mvn -q spotless:apply test` → xanh; chạy service local như Step 4 và `curl -s localhost:8089/v3/api-docs -o ../docs/superpowers/specs/job-api-docs.json` (dùng cho Task 8).
- [ ] **Step 6: Commit** — `feat(report-job): API đọc cho màn vận hành job, chi tiết lần chạy`

---

### Task 7: Kiểm thử đầu-cuối backend

**Files:**
- Modify: `src/test/java/com/system/reportjob/e2e/EndToEndTaskExecutionTest.java`

- [ ] **Step 1: Viết test** `manualTriggerShowsUpAsSucceededRunWithActor`: tạo definition `ECHO`, task cron xa, start, gọi `POST /api/tasks/trigger-now/{id}` với JWT (`jwt()` post-processor, quyền `job.task.operate`, sub = ACTOR), chờ (Awaitility ≤ 10s) `GET /api/task-history/search?taskId=` có 1 dòng `SUCCEEDED`, `triggerSource=MANUAL`, `triggeredBy=ACTOR`; `GET /api/tasks/{id}` → `lastRun.status=SUCCEEDED`.
- [ ] **Step 2: Chạy** `mvn -q test -Dtest=EndToEndTaskExecutionTest` → PASS (nếu fail, sửa ở task tương ứng, không vá trong test).
- [ ] **Step 3: Commit** — `test(report-job): e2e chạy ngay → lịch sử có người bấm`

---

### Task 8: Package `@vsp/api-job` và cấu hình

**Files (repo `vsp-frontend`):**
- Create: `packages/api-job/{package.json, tsconfig.json, openapi/job.json, src/index.ts, src/index.test.ts, src/generated/schema.d.ts}`
- Modify: `packages/config/src/runtime-config.ts` (thêm `job?: string` vào `apis`), `platform/console/public/config.json` (`"job": "/svc/job"`), `platform/console/vite.config.ts` (`job: process.env.VSP_JOB_URL ?? 'http://localhost:8089'`), `platform/console/package.json` (dep `@vsp/api-job: workspace:*`)

**Interfaces:**
- Produces: `createJobClient(baseUrl: string, getToken: () => Promise<string|undefined>)` (openapi-fetch, middleware như `@vsp/api-file`); `type JobClient`; `unwrap<T>(result: { data?: { data?: T } }): T` (mở lớp `ApiResponse`); `toProblem(status, body)` đọc `body.message`. Type alias: `TaskOverview = S['TaskOverviewResponse']`, `TaskDetail = S['TaskDetailResponse']`, `RunItem = S['TaskExecutionHistoryResponse']`, `RunDetail = S['TaskExecutionDetailResponse']`, `TaskPage`, `RunPage` (tên schema theo `job.json` sinh ở Task 6).
- [ ] **Step 1:** Copy `vsp-job-quartz/docs/superpowers/specs/job-api-docs.json` → `packages/api-job/openapi/job.json`; script `gen:api` (`openapi-typescript openapi/job.json -o src/generated/schema.d.ts`), `pull:api` (`curl -sf http://localhost:8089/v3/api-docs -o openapi/job.json && pnpm gen:api`); chạy `pnpm -F @vsp/api-job gen:api`.
- [ ] **Step 2: Viết test** `index.test.ts` theo mẫu `packages/api-file/src/index.test.ts`: `gan_bearer_token`, `mo_lop_api_response` (`unwrap({data:{success:true,status:200,message:null,data:{x:1}}})` → `{x:1}`), `loi_nem_problem_error_voi_message` (403 body `{"success":false,"status":403,"message":"Không có quyền truy cập"}` → `ProblemError` status 403, `detail` đúng).
- [ ] **Step 3: Chạy, fail → cài `src/index.ts` → chạy lại** `pnpm -F @vsp/api-job test typecheck lint` → xanh. Chạy `pnpm -F @vsp/config test` → xanh.
- [ ] **Step 4: Commit** — `feat(api-job): client admin API của job service`

---

### Task 9: Module `job` — khung và trang Tasks

**Files:**
- Create: `platform/console/src/modules/job/{index.tsx, JobRoot.tsx, api.ts, perms.ts, format.ts, format.test.ts, components/TaskStateBadge.tsx, components/RunStatusBadge.tsx, pages/TasksPage.tsx, pages/tasks.test.tsx, tests/render.tsx}`
- Modify: `platform/console/src/modules/registry.ts` (thêm `jobModule` sau `fileModule`), `registry.test.ts` nếu nó liệt kê module

**Interfaces:**
- Consumes: Task 8 `createJobClient`, `unwrap`, types.
- Produces: `JOB_PERMS = { taskView: 'job.task.view', taskOperate: 'job.task.operate', definitionManage: 'job.definition.manage' } as const`; `useJobClient()`; `jobRoutes: RouteObject[]` (paths tương đối `/job`: index → `tasks`, `tasks`, `tasks/:id`, `runs`, `runs/:id`; Task 10–11 thay page placeholder); `<TaskStateBadge state />` (`NORMAL` xanh "Đang chạy theo lịch", `PAUSED` vàng "Tạm dừng", `ERROR` đỏ "Lỗi", `BLOCKED` cam "Đang bận", `COMPLETE` xám "Đã xong", `NONE` xám "Chưa lên lịch"); `<RunStatusBadge status />` (`RUNNING` "Đang chạy", `SUCCEEDED` "Thành công", `FAILED` "Lỗi", `SKIPPED` "Bỏ qua", `ABANDONED` "Bị bỏ dở"); `format.ts`: `formatDuration(ms: number|null) -> string` (`41000 → "41s"`, `125000 → "2m 5s"`, null → "—"), `formatSchedule(t: TaskOverview) -> string` (CRON: biểu thức; SIMPLE: "Mỗi N giây"; CALENDAR_INTERVAL: "Mỗi N ngày"; DAILY_TIME_INTERVAL: "Mỗi N phút, HH:mm–HH:mm"), `shortId(uuid) -> string` (8 ký tự đầu + "…").
- [ ] **Step 1: Viết test** `format.test.ts` cho 3 hàm trên với các giá trị ở Interfaces. `tasks.test.tsx` (mock `fetch` như `modules/file/pages/files.test.tsx`, `renderJobApp('/job/tasks', perms)`):
  - `hien_danh_sach_task_voi_trang_thai_va_lan_chay` (badge "Tạm dừng", lần chạy trước "Thành công · 41s").
  - `hien_gach_ngang_khi_task_chua_chay` (`state:'NONE'`, `nextFireTime:null`, `lastRun:null` → các ô hiện "—", badge "Chưa lên lịch").
  - `an_nut_thao_tac_khi_thieu_quyen_operate` (perms `['job.task.view']` → không có nút "Chạy ngay").
  - `chay_ngay_hoi_xac_nhan_roi_goi_api` (bấm "Chạy ngay" → modal "Chạy ngay task …?" → "Xác nhận" → `POST /api/tasks/trigger-now/{id}` → thông báo "Đã yêu cầu chạy").
  - `tam_dung_goi_pause_va_tai_lai` (`PUT /api/tasks/pause/{id}` rồi refetch search).
  - `loi_thao_tac_hien_thong_bao_va_giu_trang_thai` (pause trả 409 `{"message":"Task chưa được lên lịch"}` → thông báo đỏ chứa message; badge vẫn "Đang chạy theo lịch").
  - `loc_theo_ten_va_trang_thai_ghi_len_url` (`?keyword=eod&state=PAUSED` → request có đúng query).
  - `thieu_cau_hinh_apis_job_hien_canh_bao`.
- [ ] **Step 2: Chạy, xác nhận fail** — `pnpm -F console test -- modules/job`.
- [ ] **Step 3: Cài** theo mẫu module `file` (`FileRoot` → `JobRoot`, guard + `Forbidden`, nav "Job" với "Tasks" `/job/tasks` và "Lịch sử chạy" `/job/runs`, cả hai `perms: [J.taskView]`). TasksPage: TanStack Query `['job','tasks',params]`, `refetchInterval: 30_000`; cột theo mockup spec 5.2; tooltip badge Tạm dừng "bởi {shortId(pausedBy)} lúc {pausedAt}"; ô lần chạy trước là link `/job/runs/{lastRun.id}`; tên task link `/job/tasks/{id}`; modal xác nhận cho "Chạy ngay" và "Tạm dừng" ("Tiếp tục" không cần); lỗi qua `ProblemError` → `notifications.show({color:'red', message: detail})`. Trang `tasks/:id`, `runs`, `runs/:id` tạm dùng `PlaceholderPage`.
- [ ] **Step 4: Chạy lại** `pnpm -F console test typecheck lint` → xanh.
- [ ] **Step 5: Commit** — `feat(console): module job — trang Tasks (xem, chạy ngay, tạm dừng, tiếp tục)`

---

### Task 10: Trang Lịch sử chạy và Chi tiết task

**Files:**
- Create: `modules/job/components/RunsTable.tsx`, `modules/job/pages/{RunsPage.tsx, TaskDetailPage.tsx, runs.test.tsx, taskDetail.test.tsx}`
- Modify: `modules/job/index.tsx` (thay placeholder của `runs`, `tasks/:id`)

**Interfaces:**
- Consumes: Task 9 `useJobClient`, badges, `format.ts`.
- Produces: `<RunsTable query: {taskId?, status?, triggerSource?, from?, to?}, pageSize?: number, showTaskColumn?: boolean />` (tự gọi `GET /api/task-history/search`, sắp xếp mặc định theo server, dòng bấm được → `/job/runs/{id}`; cột: Bắt đầu, Task, Trạng thái, Thời lượng, Nguồn ("Lịch" | "Thủ công · {shortId(triggeredBy)}"), Thông điệp (cắt 80 ký tự)). Dòng `RUNNING`: thời lượng = now − startTime, bảng `refetchInterval: 10_000` khi có dòng `RUNNING`.
- [ ] **Step 1: Viết test.** `runs.test.tsx`: `loc_ghi_len_url_va_gui_dung_query` (chọn trạng thái "Lỗi", nguồn "Thủ công", khoảng ngày → URL `?status=FAILED&triggerSource=MANUAL&from=…&to=…`, request có đúng tham số, `from`/`to` là ISO đầu ngày/cuối ngày giờ địa phương), `mo_link_giu_bo_loc` (render `/job/runs?status=FAILED` → request có `status=FAILED`), `dong_dang_chay_hien_thoi_gian_da_chay`. `taskDetail.test.tsx`: `hien_lich_day_du_va_20_lan_chay_gan_nhat` (request history có `taskId` và `size=20`), `an_expression_khi_api_tra_null` (không có khối "Expression"), `hien_expression_khi_co`.
- [ ] **Step 2: Chạy, fail → cài → chạy lại** `pnpm -F console test typecheck lint` → xanh. Bộ lọc task ở RunsPage: Select lấy từ `GET /api/tasks/search?size=200`.
- [ ] **Step 3: Commit** — `feat(console): lịch sử chạy job và chi tiết task`

---

### Task 11: Trang Chi tiết lần chạy

**Files:**
- Create: `modules/job/pages/{RunDetailPage.tsx, runDetail.test.tsx}`, `modules/job/components/ResultSummary.tsx`
- Modify: `modules/job/index.tsx` (thay placeholder `runs/:id`)

**Interfaces:**
- Consumes: Task 8 `RunDetail`, Task 9 badges/format.
- Produces: `<ResultSummary jobType?: string, summary: Record<string, unknown> | null, status, message />` — có `httpStatus` → khối HTTP (Mã HTTP, Method, Host, Số byte); có `steps` → `exitStatus` + bảng step (Tên, Trạng thái, Đọc, Ghi, Bỏ qua, Commit, Rollback); `status==='SKIPPED'` → Alert "Bỏ qua" với `message`; còn lại key–value; rỗng → "Không có dữ liệu kết quả".
- [ ] **Step 1: Viết test** `runDetail.test.tsx`: `http_call_hien_ma_http_host_byte`, `batch_hien_bang_step`, `skipped_hien_ly_do`, `failed_hien_loai_loi_va_stack_trace_thu_gon` (stack trace ẩn tới khi bấm "Xem stack trace"; có nút copy), `request_id_co_nut_copy`, `khong_ton_tai_hien_404` (API 404 → "Không tìm thấy lần chạy"), `thu_cong_hien_nguoi_bam`.
- [ ] **Step 2: Chạy, fail → cài → chạy lại** `pnpm -F console test typecheck lint` → xanh.
- [ ] **Step 3: Kiểm tay** (tuỳ chọn khi có môi trường): chạy service job local (Task 6 Step 4), `pnpm -F console dev`, đăng nhập dev, mở `/job/tasks`, bấm "Chạy ngay" task ECHO, mở chi tiết lần chạy mới.
- [ ] **Step 4: Commit** — `feat(console): chi tiết lần chạy job (kết quả HTTP/batch, lỗi, requestId)`
