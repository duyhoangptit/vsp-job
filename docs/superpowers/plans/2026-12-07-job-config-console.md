# Cấu hình job trên Platform Console — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Quản trị viên IT tạo/sửa task (kèm Job Definition mới tại chỗ), cấu hình lịch theo từng kiểu trigger có xem trước 5 lần chạy, quản lý Job Definitions, và tạm dừng/tiếp tục/chạy ngay/xoá ngay trên trang chi tiết task.

**Architecture:** Backend `system-report-job` (Clean Architecture `domain` ← `usecase` ← `infrastructure`/`presentation`): trigger áp múi giờ cho mọi kiểu + `startAt`; endpoint preview tính bằng `QuartzTriggerFactory`; `POST /api/tasks` nhận cả gói (definition mới + `startNow`), kiểm tra hết trước khi ghi, lưu definition + task trong một transaction JPA ở adapter rồi mới lên lịch Quartz; `PUT /api/tasks/{id}` chỉ dựng lại trigger khi lịch đổi và giữ trạng thái tạm dừng. Frontend thêm form task, màn Job Definitions và hàng nút trên chi tiết task trong module console `job`.

**Tech Stack:** Java 21, Spring Boot 4.1, Quartz (JDBC, `LocalDataSourceJobStore`), JPA + Flyway, Jackson 2 (`com.fasterxml`), Testcontainers PG16, spotless (palantir). React 19, Mantine 8 (`@mantine/form`, `@mantine/dates`), TanStack Query, react-router 7, openapi-fetch, vitest + testing-library + msw.

**Spec:** `docs/superpowers/specs/2026-12-07-job-config-console-design.md`

**Repo:** Task 1–7 trong `vsp-job-quartz/system-report-job` (lệnh chạy từ thư mục này; đường dẫn Java dưới đây viết tắt `…/` = `src/main/java/com/system/reportjob/`, test `t/` = `src/test/java/com/system/reportjob/`). Task 8–10 trong `vsp-frontend` (module `platform/console/src/modules/job`, viết tắt `job/`). Repo `vsp-job-quartz` đang có thay đổi staged không liên quan trong `notification-platform/`: **không** commit chúng — luôn `git add` đúng file và `git commit -- <files>`.

## Global Constraints

- Không đổi đường dẫn/method của API hiện có; định dạng `ApiResponse{success,status,message,data}` giữ nguyên. Ngoại lệ duy nhất đã duyệt: `data` của `POST /api/tasks` đổi thành `CreateTaskResponse` (Task 5).
- `domain/` không import Spring/JPA/Quartz/Jackson. Controller chỉ gọi `usecase/ports/in`.
- **Không bọc use case/controller trong transaction** (CLAUDE.md, mục Quartz writes): transaction JPA gộp chỉ nằm trong adapter persistence; ghi Quartz nằm trong method `@Transactional` của `QuartzSchedulerGatewayAdapter`.
- Schema chỉ đổi qua Flyway, migration mới `V15__task_trigger_start_at.sql`; không sửa migration cũ.
- `timezoneId` rỗng/null = `UTC` cho **mọi** kiểu trigger (giữ hành vi task cũ). Form Tạo mặc định `Asia/Ho_Chi_Minh`; form Sửa hiện `UTC` cho task cũ không có múi giờ và gửi `UTC` rõ ràng.
- `startAt`: `LocalDateTime` giờ địa phương theo `timezoneId`, chuỗi `yyyy-MM-ddTHH:mm:ss` không offset; chỉ cho `SIMPLE` và `CALENDAR_INTERVAL`; null = bắt đầu ngay.
- Preview: mặc định 5 mốc, tối đa 20; "bây giờ" lấy từ `Clock` bean; bỏ qua `calendarName`.
- `expression` chỉ trả cho người có `job.definition.manage`, ngược lại `null` (cả ở danh sách definition). Mẫu expression không chứa token/URL nội bộ thật.
- Quyền: `job.task.view`, `job.task.operate`, `job.task.manage`, `job.definition.manage`. Ma trận mới ở spec §4.5.
- Lỗi mới: `ErrorCode.JOB_TYPE_UNKNOWN("job_type.unknown")` → 400.
- Frontend: chữ hiển thị tiếng Việt; tên test theo kiểu `snake_case_tieng_viet` như các test sẵn có.
- Mỗi task kết thúc bằng `mvn -q spotless:apply test` (backend, cần Docker) hoặc `pnpm -F @vsp/platform-console test typecheck lint` (frontend) xanh rồi commit.

## Review Focus

1. IT dán cron 5 trường kiểu Unix (`0 8 * * 1`, chép từ crontab.guru) → 400 `cron.invalid` với message nhắc "cron Quartz có trường giây", form hiện lỗi dưới phần Lịch, không 500 (Task 2: `previewRejectsUnixFiveFieldCron`; Task 9: `cron_sai_hien_loi_duoi_phan_lich`).
2. Múi giờ gõ sai (`GMT+7 Ha Noi`) → 400 `validation.error` nêu `timezoneId`, không 500 và không ghi gì (Task 1: `rejectsUnknownTimezone`; Task 5: `createWithBadTimezoneWritesNothing`).
3. `DAILY_TIME_INTERVAL` giờ kết thúc trước giờ bắt đầu (17:30 → 08:00) → 400 `validation.error`, không 500 (Task 1: `dailyIntervalRejectsEndBeforeStart`).
4. Bấm "Lưu" hai lần liên tiếp → chỉ một request tạo task (Task 9: `bam_luu_hai_lan_chi_tao_mot_task`).
5. Expression chỉ toàn khoảng trắng → coi như rỗng (null), không báo JSON sai; expression `null`/mảng JSON hợp lệ vẫn được nhận (Task 3: `blankExpressionIsTreatedAsNull`).

---

### Task 1: Múi giờ cho mọi kiểu trigger và `startAt`

**Files:**
- Create: `…/domain/model/TaskTimezone.java`
- Modify: `…/domain/model/TriggerDefinition.java` (`Simple`, `CalendarInterval` thêm `startAt`; `DailyTimeInterval` kiểm end > start), `…/domain/model/ScheduledTask.java` (kiểm `timezoneId` qua `TaskTimezone`)
- Modify: `…/infrastructure/scheduler/QuartzTriggerFactory.java` (inject `Clock`, áp múi giờ, `startAt`)
- Create: `src/main/resources/db/migration/V15__task_trigger_start_at.sql` (`ALTER TABLE tasks ADD COLUMN start_at timestamp NULL;`)
- Modify: `…/infrastructure/persistence/entity/TaskEntity.java` (`startAt` `LocalDateTime`), `…/infrastructure/persistence/adapter/TaskRepositoryAdapter.java` (map hai chiều)
- Modify: `…/presentation/dto/response/TaskOverviewResponse.java` (thêm `LocalDateTime startAt`)
- Test: `t/domain/model/TriggerDefinitionTest.java`, `t/domain/model/ScheduledTaskTest.java`, `t/infrastructure/scheduler/QuartzTriggerFactoryTest.java`, `t/infrastructure/persistence/adapter/TaskRepositoryAdapterTest.java`

**Interfaces:**
- Produces: `TaskTimezone.resolve(String timezoneId) -> java.time.ZoneId` (null/blank → `ZoneOffset.UTC`; sai → `IllegalArgumentException("timezoneId không hợp lệ: " + id)`).
- Produces: `TriggerDefinition.Simple(int intervalInSeconds, int repeatCount, LocalDateTime startAt)`, `TriggerDefinition.CalendarInterval(int intervalInDays, LocalDateTime startAt)`; giữ constructor cũ không có `startAt` (= null) để code/test hiện có biên dịch được.
- Produces: `QuartzTriggerFactory(Clock clock)`; `Trigger build(ScheduledTask task)` (chữ ký giữ nguyên); `Trigger buildFor(TriggerKey key, TriggerDefinition trigger, String timezoneId)` dùng lại cho preview (Task 2).

- [ ] **Step 1: Viết test domain**

```java
// TriggerDefinitionTest
@Test void dailyIntervalRejectsEndBeforeStart() {
    assertThatThrownBy(() -> new TriggerDefinition.DailyTimeInterval(LocalTime.of(17, 30), LocalTime.of(8, 0), 30))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("endingDailyAt");
}
@Test void simpleKeepsStartAt() {
    var at = LocalDateTime.of(2026, 12, 14, 8, 0);
    assertThat(new TriggerDefinition.Simple(60, -1, at).startAt()).isEqualTo(at);
    assertThat(new TriggerDefinition.Simple(60, -1).startAt()).isNull();
}
// ScheduledTaskTest
@Test void rejectsUnknownTimezone() {
    assertThatThrownBy(() -> task("GMT+7 Ha Noi")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("timezoneId");
}
@Test void blankTimezoneIsAllowed() { assertThatNoException().isThrownBy(() -> task(null)); }
```

- [ ] **Step 2: Viết test factory** (`QuartzTriggerFactoryTest`, `Clock.fixed(Instant.parse("2026-12-07T00:00:00Z"), UTC)`; mỗi test đặt `TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))` trong `@BeforeEach` và khôi phục ở `@AfterEach` để chứng minh không phụ thuộc giờ JVM)

```java
@Test void dailyIntervalUsesTaskTimezone() {
    Trigger t = factory.build(task(new DailyTimeInterval(LocalTime.of(8,0), LocalTime.of(17,30), 30), "Asia/Ho_Chi_Minh"));
    assertThat(t.getFireTimeAfter(Date.from(clockNow))).isEqualTo(Date.from(Instant.parse("2026-12-07T01:00:00Z")));
}
@Test void calendarIntervalAnchorsOnStartAtInTaskTimezone() {
    Trigger t = factory.build(task(new CalendarInterval(2, LocalDateTime.of(2026,12,8,8,0)), "Asia/Ho_Chi_Minh"));
    assertThat(TriggerUtils.computeFireTimes((OperableTrigger) t, null, 3)).extracting(Date::toInstant)
        .containsExactly(Instant.parse("2026-12-08T01:00:00Z"), Instant.parse("2026-12-10T01:00:00Z"), Instant.parse("2026-12-12T01:00:00Z"));
}
@Test void calendarIntervalPastStartAtKeepsTimeOfDay() {
    // startAt 2026-12-01 08:00 VN (đã qua) → mốc kế tiếp sau "bây giờ" vẫn là 08:00 VN
    Trigger t = factory.build(task(new CalendarInterval(2, LocalDateTime.of(2026,12,1,8,0)), "Asia/Ho_Chi_Minh"));
    assertThat(t.getFireTimeAfter(Date.from(clockNow)).toInstant().atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalTime()).isEqualTo(LocalTime.of(8,0));
}
@Test void simpleWithoutStartAtStartsAtClockNow() {
    assertThat(factory.build(task(new Simple(60, -1), null)).getStartTime().toInstant()).isEqualTo(clockNow);
}
@Test void blankTimezoneMeansUtcForDailyInterval() {
    Trigger t = factory.build(task(new DailyTimeInterval(LocalTime.of(8,0), LocalTime.of(9,0), 30), null));
    assertThat(t.getFireTimeAfter(Date.from(clockNow))).isEqualTo(Date.from(Instant.parse("2026-12-07T08:00:00Z")));
}
```

- [ ] **Step 3: Chạy để thấy fail**

Run: `mvn -q test -Dtest='TriggerDefinitionTest,ScheduledTaskTest,QuartzTriggerFactoryTest'`
Expected: FAIL (biên dịch: chưa có `startAt`, constructor `QuartzTriggerFactory(Clock)`).

- [ ] **Step 4: Cài đặt domain + factory.** Factory: `ZoneId zone = TaskTimezone.resolve(timezoneId)`; `inTimeZone(TimeZone.getTimeZone(zone))` cho CRON, DAILY_TIME_INTERVAL, CALENDAR_INTERVAL; `startAt` = `startAt != null ? startAt.atZone(zone).toInstant() : clock.instant()`. Nếu `QuartzTriggerFactory` đang được tạo bằng `new` ở test khác, sửa các chỗ đó truyền `Clock`.

- [ ] **Step 5: Viết test persistence** (`TaskRepositoryAdapterTest`): `savesAndReadsStartAtForCalendarInterval` — lưu `CalendarInterval(2, 2026-12-08T08:00)`, đọc lại bằng `findById` → `startAt` bằng nhau; `FlywayMigrationTest` vẫn xanh (V15 chạy).

- [ ] **Step 6: Cài đặt** V15, `TaskEntity.startAt` (`@Column(name = "start_at")`), mapping trong `TaskRepositoryAdapter`, `TaskOverviewResponse.startAt` (lấy từ `Simple`/`CalendarInterval`, còn lại null).

- [ ] **Step 7: Chạy toàn bộ**

Run: `mvn -q spotless:apply test`
Expected: PASS

- [ ] **Step 8: Commit**

```bash
git add src/main/java src/test/java src/main/resources/db/migration/V15__task_trigger_start_at.sql
git commit -m "feat(job): áp múi giờ cho mọi kiểu trigger, thêm startAt" -- src/main/java src/test/java src/main/resources/db/migration/V15__task_trigger_start_at.sql
```

---

### Task 2: Xem trước lịch chạy (`POST /api/tasks/schedule-preview`)

**Files:**
- Create: `…/presentation/mapper/TriggerRequestMapper.java` (chuyển `switch` dựng `TriggerDefinition` từ `TaskController.toCommand` sang đây, thêm `startAt`)
- Create: `…/presentation/dto/request/SchedulePreviewRequest.java`, `…/presentation/dto/response/SchedulePreviewResponse.java`
- Modify: `…/presentation/dto/request/CreateTaskRequest.java` (thêm `LocalDateTime startAt`, `@Schema(type="string", example="2026-12-14T08:00:00")`)
- Modify: `…/usecase/ports/out/SchedulerGatewayPort.java`, `…/infrastructure/scheduler/QuartzSchedulerGatewayAdapter.java`
- Modify: `…/usecase/ports/in/TaskManagementUseCase.java`, `…/usecase/service/TaskOrchestrator.java`, `…/presentation/controller/TaskController.java`
- Modify: `…/infrastructure/common/CronExpressionValidator.java` (message khi đúng 5 trường)
- Modify: `…/infrastructure/security/SecurityConfig.java` (`POST /api/tasks/schedule-preview` → `TASK_MANAGE`)
- Test: `t/infrastructure/scheduler/QuartzSchedulerGatewayAdapterTest.java` (hoặc `QuartzTriggerFactoryTest` nếu preview nằm ở factory), `t/usecase/service/TaskOrchestratorTest.java`, `t/infrastructure/web/controller/TaskControllerTest.java`, `t/infrastructure/security/SecurityConfigTest.java`

**Interfaces:**
- Consumes: `QuartzTriggerFactory.buildFor(...)` (Task 1).
- Produces: `TriggerRequestMapper.toTrigger(TriggerType type, String cronExpression, Integer intervalInSeconds, Integer repeatCount, Integer intervalInDays, Integer intervalInMinutes, LocalTime startingDailyAt, LocalTime endingDailyAt, LocalDateTime startAt) -> TriggerDefinition` (static; thiếu field bắt buộc → `IllegalArgumentException(field + " là bắt buộc với triggerType " + type)` như hiện nay).
- Produces: `SchedulerGatewayPort.previewFireTimes(TriggerDefinition trigger, String timezoneId, int count) -> List<Instant>`; `TaskManagementUseCase.previewSchedule(TriggerDefinition trigger, String timezoneId, int count) -> List<Instant>` (kiểm `1 ≤ count ≤ 20`, ngoài khoảng → `IllegalArgumentException`; gọi `TaskTimezone.resolve` trước).
- Produces: `SchedulePreviewRequest(@NotNull TriggerType triggerType, @ValidCron String cronExpression, Integer intervalInSeconds, Integer repeatCount, Integer intervalInDays, Integer intervalInMinutes, LocalTime startingDailyAt, LocalTime endingDailyAt, LocalDateTime startAt, String timezoneId, Integer count)` (count null → 5); `SchedulePreviewResponse(List<Instant> fireTimes)`.

- [ ] **Step 1: Viết test**

```java
// Gateway/factory (Clock cố định 2026-12-07T00:00:00Z — thứ Hai)
@Test void previewCronInVietnamTime() {
    assertThat(gateway.previewFireTimes(new Cron("0 0 8 ? * MON"), "Asia/Ho_Chi_Minh", 5)).containsExactly(
        Instant.parse("2026-12-07T01:00:00Z"), Instant.parse("2026-12-14T01:00:00Z"), Instant.parse("2026-12-21T01:00:00Z"),
        Instant.parse("2026-12-28T01:00:00Z"), Instant.parse("2027-01-04T01:00:00Z"));
}
@Test void previewSimpleRepeatsEveryInterval() {
    assertThat(gateway.previewFireTimes(new Simple(600, -1), null, 3)).containsExactly(
        Instant.parse("2026-12-07T00:00:00Z"), Instant.parse("2026-12-07T00:10:00Z"), Instant.parse("2026-12-07T00:20:00Z"));
}
@Test void previewDailyIntervalWithinWindow() { /* 08:00–09:00 VN, 30 phút → 01:00Z, 01:30Z, 02:00Z, rồi 01:00Z ngày sau */ }
// Controller
@Test void previewRejectsUnixFiveFieldCron() {
    mvc.perform(post("/api/tasks/schedule-preview").contentType(JSON).content("{\"triggerType\":\"CRON\",\"cronExpression\":\"0 8 * * 1\"}"))
       .andExpect(status().isBadRequest())
       .andExpect(jsonPath("$.message", containsString("giây")));
}
@Test void previewRejectsCountAboveTwenty() { /* count=21 → 400 */ }
@Test void previewRejectsUnknownTimezone() { /* timezoneId "GMT+7 Ha Noi" → 400, message chứa "timezoneId" */ }
// SecurityConfigTest matrix: thêm
arguments(POST, "/api/tasks/schedule-preview", TASK_MANAGE, 200),
arguments(POST, "/api/tasks/schedule-preview", TASK_OPERATE, 403),
```

- [ ] **Step 2: Chạy để thấy fail**

Run: `mvn -q test -Dtest='QuartzSchedulerGatewayAdapterTest,TaskControllerTest,SecurityConfigTest,TaskOrchestratorTest'`
Expected: FAIL

- [ ] **Step 3: Cài đặt.** Preview: `TriggerUtils.computeFireTimes((OperableTrigger) factory.buildFor(TriggerKey.triggerKey("preview"), trigger, tz), null, count)`; không chạm scheduler, không cần `@Transactional`. `TaskController.toCommand` dùng `TriggerRequestMapper`. `CronExpressionValidator`: khi chuỗi tách được đúng 5 trường, message `"Cron Quartz cần 6–7 trường, bắt đầu bằng giây (vd 0 0 8 ? * MON)"`.

- [ ] **Step 4: Chạy toàn bộ**

Run: `mvn -q spotless:apply test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add src/main/java src/test/java
git commit -m "feat(job): API xem trước lịch chạy" -- src/main/java src/test/java
```

---

### Task 3: Danh mục job type, kiểm tra definition

**Files:**
- Create: `…/domain/model/JobTypeInfo.java` (`record JobTypeInfo(String jobType, String sampleExpression)`)
- Modify: `…/infrastructure/jobactions/JobAction.java` (thêm `String jobType()`; `matches` thành `default boolean matches(String t) { return jobType().equals(t); }`; thêm `default String sampleExpression() { return "{}"; }`)
- Modify: 5 action (`HttpCallJobAction`, `BankingEodJobAction`, `SpringBatchJobAction`, `EchoInProcessJobAction`, `PayrollJobAction`): khai báo `jobType()`, override `sampleExpression()` với JSON mẫu đúng các khoá mà action đó đọc (giá trị giả: `https://example.invalid/...`, `"<token>"`)
- Modify: `…/usecase/ports/out/JobActionExecutorPort.java`, `…/infrastructure/jobactions/JobActionRegistry.java`
- Modify: `…/domain/exception/ErrorCode.java` (+`JOB_TYPE_UNKNOWN("job_type.unknown")`), `…/infrastructure/common/GlobalExceptionHandler.java` (`statusFor` → 400), `src/main/resources/messages.properties` (`job_type.unknown=Loại job không được hỗ trợ: {0}`), `messages_en.properties` (`Unsupported job type: {0}`)
- Modify: `…/usecase/service/JobDefinitionService.java` (gọi `validate` trước `create`/`update`; chuẩn hoá expression trắng → null)
- Test: `t/infrastructure/jobactions/JobActionRegistryTest.java`, `t/usecase/service/JobDefinitionServiceTest.java`, `t/infrastructure/common/GlobalExceptionHandlerTest.java`

**Interfaces:**
- Produces: `JobActionExecutorPort.validate(String jobType, String expression)` — jobType không có action → `BusinessException(ErrorCode.JOB_TYPE_UNKNOWN, jobType)`; expression khác null và không parse được bằng `ObjectMapper.readTree` → `BusinessException(ErrorCode.VALIDATION_ERROR, "expression không phải JSON hợp lệ")`.
- Produces: `JobActionExecutorPort.jobTypes() -> List<JobTypeInfo>` sắp theo `jobType`.
- Produces: `JobDefinitionService` chuẩn hoá: `expression` `isBlank()` → `null` trước khi validate/lưu (dùng lại ở Task 5 qua `JobDefinitionService`'s static helper `normalizeExpression(String)`).

- [ ] **Step 1: Viết test**

```java
// JobActionRegistryTest
@Test void validateRejectsUnknownJobType() {
    assertThatThrownBy(() -> registry.validate("NOPE", null)).isInstanceOf(BusinessException.class)
        .extracting("errorCode").isEqualTo(ErrorCode.JOB_TYPE_UNKNOWN);
}
@Test void validateRejectsBrokenJson() { /* "HTTP_CALL", "{url:" → VALIDATION_ERROR */ }
@Test void validateAcceptsJsonNullAndArray() { /* "null", "[]" không ném */ }
@Test void jobTypesListsEveryActionWithParsableSample() {
    assertThat(registry.jobTypes()).extracting(JobTypeInfo::jobType)
        .containsExactly("BANKING_EOD", "BANK_SALARY_PAYROLL", "ECHO", "EXPORT_USERS", "HTTP_CALL");
    registry.jobTypes().forEach(i -> assertThatNoException().isThrownBy(() -> new ObjectMapper().readTree(i.sampleExpression())));
}
// JobDefinitionServiceTest
@Test void blankExpressionIsTreatedAsNull() { /* create("ECHO", "   ", ..) → saved expression null, validate("ECHO", null) được gọi */ }
@Test void createRejectsUnknownJobTypeWithoutSaving() { /* verify(repositoryPort, never()).save(any()) */ }
```

- [ ] **Step 2: Chạy để thấy fail** — `mvn -q test -Dtest='JobActionRegistryTest,JobDefinitionServiceTest,GlobalExceptionHandlerTest'` → FAIL.
- [ ] **Step 3: Cài đặt** theo Interfaces. Trước khi viết `sampleExpression` của mỗi action, đọc chỗ action đó parse `definition.expression()` để mẫu dùng đúng tên khoá.
- [ ] **Step 4: Chạy toàn bộ** — `mvn -q spotless:apply test` → PASS.
- [ ] **Step 5: Commit** — `git add src/main src/test && git commit -m "feat(job): danh mục job type và kiểm tra job definition" -- src/main src/test`.

---

### Task 4: API đọc Job Definition

**Files:**
- Modify: `…/usecase/ports/in/JobDefinitionUseCase.java`, `…/usecase/service/JobDefinitionService.java`
- Modify: `…/usecase/ports/out/JobDefinitionRepositoryPort.java`, `…/infrastructure/persistence/adapter/JobDefinitionRepositoryAdapter.java`, `…/infrastructure/persistence/repository/JobDefinitionJpaRepository.java`, `…/infrastructure/persistence/repository/TaskJpaRepository.java` (đếm task theo definition)
- Create: `…/domain/model/JobDefinitionSummary.java` (`record JobDefinitionSummary(JobDefinition definition, long taskCount)`)
- Create: `…/presentation/dto/response/JobDefinitionListItemResponse.java`, `…/presentation/dto/response/JobTypeResponse.java`
- Modify: `…/presentation/controller/JobDefinitionController.java`, `…/infrastructure/security/SecurityConfig.java`
- Test: `t/infrastructure/persistence/adapter/JobDefinitionRepositoryAdapterTest.java`, `t/usecase/service/JobDefinitionServiceTest.java`, `t/infrastructure/web/controller/JobDefinitionControllerTest.java`, `t/infrastructure/security/SecurityConfigTest.java`

**Interfaces:**
- Produces: `JobDefinitionRepositoryPort.search(String keyword, String jobType, Pageable pageable) -> PageResult<JobDefinitionSummary>` (keyword khớp `job_type`/`description` không phân biệt hoa thường; sắp `createdAt` giảm dần từ `BaseEntity`; `taskCount` đếm task chưa xoá mềm — đếm theo lô cho cả trang, không N+1).
- Produces: `JobDefinitionUseCase.search(String keyword, String jobType, Pageable) -> PageResult<JobDefinitionSummary>`, `JobDefinitionUseCase.get(UUID id) -> JobDefinitionSummary` (không có → `JobDefinitionNotFoundException`), `JobDefinitionUseCase.jobTypes() -> List<JobTypeInfo>`.
- Produces HTTP: `GET /api/job-definitions` → `PageResponse<JobDefinitionListItemResponse(UUID id, String jobType, String description, String expression, long taskCount)>`; `GET /api/job-definitions/{id}` → `JobDefinitionListItemResponse`; `GET /api/job-definitions/job-types` → `List<JobTypeResponse(String jobType, String sampleExpression)>`. `expression = CurrentActor.has(auth, DEFINITION_MANAGE) ? … : null`.
- Security: `GET /api/job-definitions`, `/api/job-definitions/**` → `hasAnyAuthority(TASK_MANAGE, DEFINITION_MANAGE)`.

- [ ] **Step 1: Viết test**

```java
// Adapter (Testcontainers)
@Test void searchCountsTasksPerDefinitionAndFiltersByKeyword() { /* 2 definition, 3 task gắn def A, 1 task xoá mềm gắn def A → A.taskCount == 3, keyword "báo cáo" chỉ ra A */ }
// Controller
@Test void listHidesExpressionWithoutDefinitionManage() {
    mvc.perform(get("/api/job-definitions").with(jwtWith(TASK_MANAGE))).andExpect(jsonPath("$.data.data[0].expression").value(nullValue()));
}
@Test void listShowsExpressionWithDefinitionManage() { /* … .value("{\"url\":\"x\"}") */ }
@Test void getUnknownReturns404() { /* job_definition.not_found */ }
// SecurityConfigTest matrix
arguments(GET, "/api/job-definitions", TASK_MANAGE, 200),
arguments(GET, "/api/job-definitions", DEFINITION_MANAGE, 200),
arguments(GET, "/api/job-definitions/job-types", TASK_MANAGE, 200),
arguments(GET, "/api/job-definitions", TASK_VIEW, 403),
```
Lưu ý: `/job-types` phải được map trước `/{id}` (hoặc `{id}` ràng buộc UUID) để không bị hiểu là id.

- [ ] **Step 2: Chạy để thấy fail** — `mvn -q test -Dtest='JobDefinitionRepositoryAdapterTest,JobDefinitionServiceTest,JobDefinitionControllerTest,SecurityConfigTest'` → FAIL.
- [ ] **Step 3: Cài đặt** theo Interfaces.
- [ ] **Step 4: Chạy toàn bộ** — `mvn -q spotless:apply test` → PASS.
- [ ] **Step 5: Commit** — `git add src/main src/test && git commit -m "feat(job): API danh sách và chi tiết job definition" -- src/main src/test`.

---

### Task 5: Tạo task cả gói (`newJobDefinition`, `startNow`)

**Files:**
- Modify: `…/presentation/dto/request/CreateTaskRequest.java` (bỏ `@NotNull` ở `jobDefinitionId`; thêm `@Valid NewJobDefinitionRequest newJobDefinition`, `Boolean startNow`)
- Create: `…/presentation/dto/request/NewJobDefinitionRequest.java` (`@NotBlank String jobType, String expression, String description`)
- Create: `…/presentation/dto/response/CreateTaskResponse.java`
- Create: `…/usecase/ports/in/CreateTaskResult.java`
- Modify: `…/usecase/ports/in/CreateTaskCommand.java` (thêm `CreateJobDefinitionCommand newJobDefinition`, `boolean startNow`; constructor cũ → `null`, `false`)
- Modify: `…/usecase/ports/in/TaskManagementUseCase.java` (`create` trả `CreateTaskResult`), `…/usecase/service/TaskOrchestrator.java`
- Modify: `…/usecase/ports/out/TaskRepositoryPort.java`, `…/infrastructure/persistence/adapter/TaskRepositoryAdapter.java`
- Modify: `…/presentation/controller/TaskController.java`
- Modify: mọi chỗ gọi `create(...)` cũ (test, e2e) cho khớp kiểu trả mới
- Test: `t/usecase/service/TaskOrchestratorTest.java`, `t/infrastructure/persistence/adapter/TaskRepositoryAdapterTest.java`, `t/infrastructure/web/controller/TaskControllerTest.java`, `t/infrastructure/security/SecurityConfigTest.java`

**Interfaces:**
- Consumes: `JobActionExecutorPort.validate` (Task 3), `JobDefinitionService.normalizeExpression` (Task 3), `TaskTimezone.resolve` (Task 1), `TriggerRequestMapper` (Task 2).
- Produces: `CreateTaskResult(ScheduledTask task, boolean scheduled, String scheduleError)`.
- Produces: `TaskRepositoryPort.saveWithNewDefinition(ScheduledTask task, JobDefinition definition) -> ScheduledTask` — `@Transactional` trong adapter, lưu definition rồi task; task lỗi thì definition rollback.
- Produces HTTP: `POST /api/tasks` → `ApiResponse<CreateTaskResponse(TaskResponse task, UUID jobDefinitionId, boolean scheduled, String scheduleError)>`.
- Quy tắc trong `TaskOrchestrator.create`:
  1. Đúng một trong `jobDefinitionId` / `newJobDefinition`, ngược lại `IllegalArgumentException("Cần đúng một trong jobDefinitionId hoặc newJobDefinition")`.
  2. Dựng `JobDefinition` mới (`UUID.randomUUID()`), `validate`; hoặc kiểm definition có sẵn tồn tại.
  3. Dựng `ScheduledTask` (kiểm múi giờ) và gọi `schedulerGatewayPort.previewFireTimes(trigger, tz, 1)` để bắt lỗi cấu hình Quartz **trước khi ghi**.
  4. Ghi: `saveWithNewDefinition` hoặc `save`.
  5. `startNow` → `scheduleTask`; `RuntimeException` → `scheduled=false`, `scheduleError` = message của nguyên nhân gốc (tên lớp nếu null), log `warn`.
- Controller: có `newJobDefinition` mà `!CurrentActor.has(auth, DEFINITION_MANAGE)` → `AccessDeniedException` (403); `startNow` null → `false`.

- [ ] **Step 1: Viết test**

```java
// TaskOrchestratorTest (Mockito)
@Test void createWithNewDefinitionAndStartNowSchedules() { /* verify saveWithNewDefinition, scheduleTask; result.scheduled() true */ }
@Test void createWithUnknownJobTypeWritesNothing() { /* validate ném JOB_TYPE_UNKNOWN → verifyNoInteractions(taskRepositoryPort), never scheduleTask */ }
@Test void createWithBadTimezoneWritesNothing() { /* "GMT+7 Ha Noi" → IllegalArgumentException, không save */ }
@Test void createWithInvalidQuartzConfigWritesNothing() { /* previewFireTimes ném → không save */ }
@Test void createKeepsTaskWhenSchedulingFails() {
    doThrow(new IllegalStateException("x", new SchedulerException("db down"))).when(gateway).scheduleTask(any());
    var r = orchestrator.create(cmdWithStartNow());
    assertThat(r.scheduled()).isFalse(); assertThat(r.scheduleError()).isEqualTo("db down");
    verify(taskRepositoryPort).save(any());
}
@Test void createRejectsBothOrNeitherDefinition() { /* hai case → IllegalArgumentException */ }
// TaskRepositoryAdapterTest (Testcontainers)
@Test void saveWithNewDefinitionRollsBackDefinitionWhenTaskFails() { /* task vi phạm NOT NULL (vd group null ở entity) → definition không còn trong DB */ }
// TaskControllerTest
@Test void createWithNewDefinitionRequiresDefinitionManage() { /* chỉ TASK_MANAGE → 403 */ }
@Test void createReturnsScheduledFlag() { /* jsonPath("$.data.scheduled").value(true), "$.data.task.id" có */ }
```

- [ ] **Step 2: Chạy để thấy fail** — `mvn -q test -Dtest='TaskOrchestratorTest,TaskRepositoryAdapterTest,TaskControllerTest'` → FAIL.
- [ ] **Step 3: Cài đặt** theo Interfaces. Trước khi đổi kiểu `data`, `grep -rn "api/tasks'" vsp-frontend` (đường dẫn repo frontend) để chắc console chưa gọi `POST /api/tasks`; nếu có, ghi lại trong commit message.
- [ ] **Step 4: Chạy toàn bộ** — `mvn -q spotless:apply test` → PASS (gồm cả e2e đã sửa kiểu trả).
- [ ] **Step 5: Commit** — `git add src/main src/test && git commit -m "feat(job): tạo task kèm job definition mới và kích hoạt ngay" -- src/main src/test`.

---

### Task 6: Sửa task (`PUT /api/tasks/{id}`)

**Files:**
- Create: `…/presentation/dto/request/UpdateTaskRequest.java` (`@NotBlank name`, `@NotBlank group`, `@NotNull triggerType`, `@ValidCron cronExpression`, các field lịch + `startAt`, `timezoneId`, `priority`, `description`)
- Create: `…/usecase/ports/in/UpdateTaskCommand.java` (`String name, String group, TriggerDefinition trigger, String timezoneId, Integer priority, String description`)
- Modify: `…/usecase/ports/in/TaskManagementUseCase.java`, `…/usecase/service/TaskOrchestrator.java`
- Modify: `…/usecase/ports/out/SchedulerGatewayPort.java`, `…/infrastructure/scheduler/QuartzSchedulerGatewayAdapter.java`
- Modify: `…/presentation/controller/TaskController.java`, `…/infrastructure/security/SecurityConfig.java` (`PUT /api/tasks/*` → `TASK_MANAGE`, đặt **sau** matcher pause/resume)
- Test: `t/usecase/service/TaskOrchestratorTest.java`, `t/infrastructure/scheduler/QuartzSchedulerGatewayAdapterTest.java`, `t/infrastructure/web/controller/TaskControllerTest.java`, `t/infrastructure/security/SecurityConfigTest.java`

**Interfaces:**
- Produces: `TaskManagementUseCase.update(UUID taskId, UpdateTaskCommand command) -> TaskOverview`. Giữ `jobDefinitionId`, `calendarName` của task cũ. Thứ tự: kiểm (múi giờ, `previewFireTimes(…,1)`) → `save` → nếu `trigger` hoặc `timezoneId` khác cũ (`Objects.equals`) thì `rescheduleTask`; nếu chỉ tên đổi thì `renameTask`; khác thì không đụng Quartz.
- Produces: `SchedulerGatewayPort.rescheduleTask(ScheduledTask task)` — `@Transactional`; state `NONE` → không làm gì; còn lại: thay job detail (`taskName` mới, `replace=true`), `rescheduleJob(triggerKey, factory.build(task))`, nếu state trước đó `PAUSED` → `pauseTrigger` trong cùng transaction.
- Produces: `SchedulerGatewayPort.renameTask(UUID taskId, String name)` — `@Transactional`; `NONE` → không làm gì; còn lại cập nhật `taskName` trong JobDataMap, giữ nguyên trigger.
- HTTP: `PUT /api/tasks/{id}` → `ApiResponse<TaskOverviewResponse>`; không tồn tại → 404 `task.not_found`.

- [ ] **Step 1: Viết test**

```java
// QuartzSchedulerGatewayAdapterTest (Testcontainers, scheduler thật)
@Test void rescheduleKeepsPausedTaskPaused() {
    gateway.scheduleTask(cronTask("0 0 8 * * ?")); gateway.pauseTask(id);
    gateway.rescheduleTask(cronTask("0 30 9 * * ?"));
    assertThat(gateway.getTriggerState(id)).isEqualTo(TriggerState.PAUSED);
    assertThat(cronOf(scheduler.getTrigger(triggerKey(id)))).isEqualTo("0 30 9 * * ?");
}
@Test void rescheduleOfUnscheduledTaskStaysUnscheduled() { /* state NONE trước và sau */ }
@Test void renameKeepsTriggerAndFireTimes() { /* nextFireTime trước == sau; jobDataMap taskName mới */ }
// TaskOrchestratorTest
@Test void updateWithOnlyNameChangeDoesNotReschedule() { /* verify renameTask, never rescheduleTask */ }
@Test void updateWithScheduleChangeReschedules() { /* verify rescheduleTask */ }
@Test void updateWithOnlyDescriptionTouchesNoQuartz() { /* verify never rescheduleTask, never renameTask */ }
@Test void updateKeepsJobDefinitionAndCalendar() { /* saved task giữ jobDefinitionId, calendarName cũ */ }
// SecurityConfigTest matrix
arguments(PUT, "/api/tasks/" + ID, TASK_MANAGE, 200),
arguments(PUT, "/api/tasks/" + ID, TASK_OPERATE, 403),
arguments(PUT, "/api/tasks/pause/" + ID, TASK_OPERATE, 200),
```

- [ ] **Step 2: Chạy để thấy fail** — `mvn -q test -Dtest='QuartzSchedulerGatewayAdapterTest,TaskOrchestratorTest,TaskControllerTest,SecurityConfigTest'` → FAIL.
- [ ] **Step 3: Cài đặt** theo Interfaces.
- [ ] **Step 4: Chạy toàn bộ** — `mvn -q spotless:apply test` → PASS.
- [ ] **Step 5: Commit** — `git add src/main src/test && git commit -m "feat(job): sửa task, chỉ dựng lại lịch khi lịch đổi" -- src/main src/test`.

---

### Task 7: Kiểm thử đầu-cuối, tài liệu, OpenAPI

**Files:**
- Create: `t/e2e/EndToEndTaskConfigTest.java`
- Modify: `system-report-job/CLAUDE.md` (bảng quyền: thêm preview/sửa task cho `job.task.manage`, đọc definition cho `manage`/`definition.manage`; mục múi giờ + `startAt`; ghi chú release: task `DAILY_TIME_INTERVAL`/`CALENDAR_INTERVAL` cũ có `timezoneId` sẽ đổi giờ khi sửa lịch hoặc `start` lại)
- Modify: `docs/superpowers/specs/job-api-docs.json` (sinh lại)

- [ ] **Step 1: Viết test e2e** (theo mẫu `EndToEndManualTriggerTest`, security tắt): `createWithNewDefinitionPreviewAndUpdatePausedTask` — gọi `schedule-preview` (cron `0 0 8 ? * MON`, VN) ra 5 mốc; `POST /api/tasks` với `newJobDefinition` `ECHO` + `startNow=true` → `scheduled=true`, `GET /api/tasks/{id}` state `NORMAL`; pause; `PUT` đổi cron → state vẫn `PAUSED`, `nextFireTime` theo cron mới; `GET /api/job-definitions` có definition với `taskCount=1`.
- [ ] **Step 2: Chạy** — `mvn -q test -Dtest=EndToEndTaskConfigTest` → PASS (nếu fail, sửa ở task sở hữu code, không vá trong test).
- [ ] **Step 3: Sinh lại OpenAPI** — `mvn test -Dtest=OpenApiDocumentationTest -Dopenapi.dump=$PWD/../docs/superpowers/specs/job-api-docs.json`; kiểm file có `/api/tasks/schedule-preview`, `/api/job-definitions/job-types`, `CreateTaskResponse`.
- [ ] **Step 4: Cập nhật `CLAUDE.md`**, chạy `mvn -q spotless:apply test` → PASS.
- [ ] **Step 5: Commit** — `git add src/test CLAUDE.md ../docs/superpowers/specs/job-api-docs.json && git commit -m "test(job): e2e cấu hình task; cập nhật tài liệu và OpenAPI" -- src/test CLAUDE.md ../docs/superpowers/specs/job-api-docs.json`.

---

### Task 8: Client API, hook thao tác task, nút trên chi tiết task

**Repo:** `vsp-frontend`.

**Files:**
- Modify: `packages/api-job/openapi/job.json` (chép từ `vsp-job-quartz/docs/superpowers/specs/job-api-docs.json`), `packages/api-job/src/generated/schema.d.ts` (`pnpm -F @vsp/api-job gen:api`)
- Modify: `job/perms.ts` (+`taskManage: 'job.task.manage'`)
- Create: `job/useTaskActions.tsx` (tách từ `TasksPage`: mutation run/pause/resume/start/delete + modal xác nhận + thông báo)
- Modify: `job/pages/TasksPage.tsx` (dùng hook; nút **+ Tạo task** ở `PageHeader` khi có `taskManage`, link `/job/tasks/new`)
- Modify: `job/pages/TaskDetailPage.tsx` (hàng nút)
- Test: `job/pages/taskDetail.test.tsx`, `job/pages/tasks.test.tsx`

**Interfaces:**
- Produces: `useTaskActions(): { run(action: TaskAction, task: { id: string; name?: string }): void; modal: ReactNode; isPending: boolean }` với `type TaskAction = 'run' | 'pause' | 'resume' | 'start' | 'delete'`. `resume`, `start` chạy ngay; `run`, `pause` hỏi xác nhận như hiện nay; `delete` yêu cầu gõ đúng tên task mới bật nút Xoá. Thành công invalidate `['job','tasks']` và `['job','task',id]`; `delete` thành công điều hướng `/job/tasks`. Lỗi hiện thông báo đỏ (giữ logic `ProblemError` hiện có).
- Nút chi tiết: `taskOperate` → Chạy ngay, Tạm dừng (state ≠ `PAUSED` và ≠ `NONE`) / Tiếp tục (`PAUSED`), Kích hoạt (`NONE`); `taskManage` → Sửa (`/job/tasks/:id/edit`), Xoá.

- [ ] **Step 1: Viết test** (msw, theo mẫu `taskDetail.test.tsx`)

```ts
it('tam_dung_tu_trang_chi_tiet', async () => { /* state NORMAL, bấm "Tạm dừng" → modal → xác nhận → gọi PUT /api/tasks/pause/{ID} */ });
it('tiep_tuc_tu_trang_chi_tiet', async () => { /* state PAUSED → nút "Tiếp tục", bấm gọi PUT resume không hỏi */ });
it('kich_hoat_task_chua_len_lich', async () => { /* state NONE → nút "Kích hoạt", không có "Tạm dừng" */ });
it('an_nut_khi_chi_co_quyen_xem', async () => { /* perms ['job.task.view'] → không có Chạy ngay/Tạm dừng/Sửa/Xoá */ });
it('xoa_can_go_dung_ten', async () => { /* nút Xoá trong modal disabled tới khi gõ 'user-export'; xong về /job/tasks */ });
it('nut_tao_task_chi_hien_khi_co_quyen_manage', async () => { /* tasks page */ });
```

- [ ] **Step 2: Chạy để thấy fail** — `pnpm -F @vsp/platform-console test -- src/modules/job` → FAIL.
- [ ] **Step 3: Cài đặt** hook + trang; test cũ của `tasks.test.tsx` phải vẫn xanh không sửa assertion.
- [ ] **Step 4: Chạy** — `pnpm -F @vsp/api-job test typecheck && pnpm -F @vsp/platform-console test typecheck lint` → PASS.
- [ ] **Step 5: Commit** — `git add packages/api-job platform/console/src/modules/job && git commit -m "feat(console/job): nút thao tác trên chi tiết task, client API mới"`.

---

### Task 9: Form Tạo / Sửa task có xem trước lịch

**Files:**
- Create: `job/pages/TaskFormPage.tsx` (một component cho cả `new` và `:id/edit`)
- Create: `job/components/ScheduleFields.tsx` (ô theo kiểu trigger + múi giờ + `startAt`), `job/components/SchedulePreview.tsx`, `job/components/JobDefinitionPicker.tsx`
- Create: `job/timezones.ts` (`Intl.supportedValuesOf('timeZone')` + `'UTC'`, mặc định `'Asia/Ho_Chi_Minh'`)
- Modify: `job/index.tsx` (route `tasks/new`, `tasks/:id/edit` guard `[J.taskManage]`; `tasks/new` đặt trước `tasks/:id`)
- Test: `job/pages/taskForm.test.tsx`

**Interfaces:**
- Consumes: `GET /api/job-definitions`, `GET /api/job-definitions/job-types`, `POST /api/tasks/schedule-preview`, `POST /api/tasks`, `PUT /api/tasks/{id}`, `GET /api/tasks/{id}` (sửa), `useTaskActions` không dùng ở đây.
- Form (`@mantine/form`) giá trị: `{ name, group (mặc định 'DEFAULT'), priority (5), description, definitionMode: 'existing'|'new', jobDefinitionId, newJobType, newExpression, newDescription, triggerType ('CRON'), cronExpression, intervalInSeconds, repeatCount (-1), intervalInDays, intervalInMinutes, startingDailyAt, endingDailyAt, startAt (Date|null → gửi 'YYYY-MM-DDTHH:mm:ss' bằng dayjs, không đổi múi giờ), timezoneId, startNow (true) }`.
- Quy tắc theo spec §5.3: "Tạo mới" chỉ khi có `definitionManage`; chọn loại job điền `sampleExpression` khi ô trống/chưa sửa, đã sửa thì `window.confirm`-kiểu modal hỏi trước khi ghi đè; JSON không parse được → lỗi dưới ô, không gửi; Sửa: phần "Việc cần chạy" chỉ đọc, không có `startNow`, `timezoneId` rỗng → `'UTC'`.
- Preview: debounce 400 ms (`useDebouncedValue`), query key `['job','preview', payload]`; hiện mốc bằng `dayjs(...).tz(timezoneId)` (thêm plugin `utc`, `timezone` nếu `format.ts` chưa có) kèm dòng "Múi giờ: <id>"; lỗi → `Text c="red"` dưới phần Lịch.
- Lưu: nút `loading`/`disabled` khi mutation pending. Tạo xong → `/job/tasks/:id`, thông báo xanh; `scheduled=false` → thông báo vàng `Đã tạo nhưng chưa kích hoạt: <scheduleError>`. Lỗi → `ProblemAlert`, giữ dữ liệu.

- [ ] **Step 1: Viết test**

```ts
it('tao_task_voi_definition_moi_gui_mot_request', async () => { /* điền form, chọn "Tạo mới" HTTP_CALL, bấm Lưu → đúng 1 POST /api/tasks, body có newJobDefinition, startNow true, timezoneId 'Asia/Ho_Chi_Minh' */ });
it('bam_luu_hai_lan_chi_tao_mot_task', async () => { /* POST trả chậm (delay), double click → 1 request */ });
it('doi_kieu_trigger_doi_o_nhap', async () => { /* chọn SIMPLE → thấy "Chu kỳ (giây)", "Bắt đầu từ"; DAILY_TIME_INTERVAL → "Giờ bắt đầu"/"Giờ kết thúc" */ });
it('xem_truoc_hien_moc_va_mui_gio', async () => { /* preview trả 2026-12-14T01:00:00Z → thấy "08:00" và "Asia/Ho_Chi_Minh" */ });
it('cron_sai_hien_loi_duoi_phan_lich', async () => { /* preview 400 message "Cron Quartz cần 6–7 trường" → text hiển thị */ });
it('khong_co_quyen_definition_khong_thay_tao_moi', async () => { /* perms [view, manage] → không có radio "Tạo mới" */ });
it('expression_json_sai_khong_gui', async () => { /* "{url:" → lỗi "JSON không hợp lệ", không có POST */ });
it('chua_kich_hoat_hien_canh_bao_vang', async () => { /* POST trả scheduled false → thông báo "Đã tạo nhưng chưa kích hoạt" */ });
it('sua_task_cu_khong_mui_gio_hien_utc', async () => { /* GET task timezoneId null → select hiện 'UTC'; Lưu → PUT body timezoneId 'UTC' */ });
```

- [ ] **Step 2: Chạy để thấy fail** — `pnpm -F @vsp/platform-console test -- src/modules/job/pages/taskForm.test.tsx` → FAIL.
- [ ] **Step 3: Cài đặt** theo Interfaces.
- [ ] **Step 4: Chạy** — `pnpm -F @vsp/platform-console test typecheck lint` → PASS.
- [ ] **Step 5: Commit** — `git add platform/console/src/modules/job && git commit -m "feat(console/job): form tạo/sửa task có xem trước lịch"`.

---

### Task 10: Màn Job Definitions

**Files:**
- Create: `job/pages/DefinitionsPage.tsx`, `job/components/DefinitionEditModal.tsx`
- Modify: `job/index.tsx` (route `definitions` guard `[J.definitionManage]`; nav con "Job Definitions" `perms: [J.definitionManage]`, icon `IconCode`)
- Test: `job/pages/definitions.test.tsx`

**Interfaces:**
- Consumes: `GET /api/job-definitions` (`keyword`, `jobType`, `page`, `size` qua helper `pageable` trong `job/api.ts`), `GET /api/job-definitions/job-types`, `PUT /api/job-definitions/{id}`, `DELETE /api/job-definitions/{id}`.
- Bảng: Loại job, Mô tả, Số task đang dùng; lọc `keyword` (TextInput) + `jobType` (Select), ghi lên URL search params như `RunsPage`. Sửa: modal dùng lại phần nhập expression của `JobDefinitionPicker` (tách thành `ExpressionInput` trong `JobDefinitionPicker.tsx` nếu cần). Xoá: disabled khi `taskCount > 0` với `Tooltip` "Đang dùng bởi N task"; 409 → thông báo đỏ.

- [ ] **Step 1: Viết test**

```ts
it('hien_danh_sach_definition_va_so_task', async () => { /* 'HTTP_CALL', 'Gửi báo cáo ngày', '3' */ });
it('khong_xoa_duoc_definition_dang_dung', async () => { /* taskCount 2 → nút Xoá disabled */ });
it('sua_definition_gui_put', async () => { /* đổi mô tả → PUT body có description mới */ });
it('loi_409_khi_xoa_hien_thong_bao', async () => { /* taskCount 0 nhưng server trả 409 job_definition.in_use → thông báo đỏ */ });
it('menu_an_khi_thieu_quyen_definition', async () => { /* perms [view] → không có link "Job Definitions" */ });
```

- [ ] **Step 2: Chạy để thấy fail** — `pnpm -F @vsp/platform-console test -- src/modules/job/pages/definitions.test.tsx` → FAIL.
- [ ] **Step 3: Cài đặt.**
- [ ] **Step 4: Chạy** — `pnpm -F @vsp/platform-console test typecheck lint` → PASS.
- [ ] **Step 5: Commit** — `git add platform/console/src/modules/job && git commit -m "feat(console/job): màn Job Definitions"`.
