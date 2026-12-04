# Màn vận hành job trên Platform Console — thiết kế

| | |
|---|---|
| Ngày | 2026-12-03 |
| Phạm vi | `vsp-job-quartz/system-report-job` (backend) + `vsp-frontend` (`packages/api-job`, module `job` của console) |
| Không đụng | `vsp-identity-service` (quyền và vai trò `job.*` đã seed ở `V202611241000__identity_seed_job_app.sql`) |

## 1. Mục đích

Admin vận hành cần một màn trên console để **theo dõi và thao tác** các job định kỳ, không phải mở Swagger hay đọc DB:

- xem danh sách task, lịch chạy, trạng thái (đang chạy theo lịch / tạm dừng / lỗi);
- tạm dừng, tiếp tục, chạy ngay một task;
- xem lần chạy lỗi và lý do;
- xem lịch sử chạy;
- xem **kết quả chi tiết** một lần chạy (thành công/lỗi/bỏ qua, mất bao lâu, ai bấm, xử lý bao nhiêu dòng, lỗi đầy đủ).

Người dùng: nhân viên có vai trò `JOB_OPERATOR` (xem + thao tác) hoặc `JOB_VIEWER` (chỉ xem); `JOB_ADMIN` có tất cả.

## 2. Mục tiêu, ngoài phạm vi, điều không được xảy ra

**Mục tiêu**
1. Service job tự xác thực JWT nhân viên của identity và kiểm quyền `job.*` cho **mọi** API nghiệp vụ.
2. Mỗi lần chạy lưu đủ để trả lời: chạy lúc nào, bao lâu, kết quả gì, do lịch hay do ai bấm, lỗi gì, xử lý bao nhiêu.
3. Console có module `job` với các trang Tasks, Chi tiết task, Lịch sử chạy, Chi tiết lần chạy.

**Ngoài phạm vi** (làm sau, việc riêng)
- Giao diện tạo/sửa/xoá task và job definition, giao diện khoá PGP (API vẫn còn, chỉ khoá bằng quyền).
- Chuẩn hoá service theo quy ước VSP (đổi package `com.system.reportjob`, `/api/v1`, problem+json, gỡ job mẫu banking/payroll/PGP).
- Dọn lịch sử chạy cũ (retention), cảnh báo khi job lỗi, chuyển job của identity (`TODO(job-service)`) sang đây.
- Bảng audit thao tác riêng (chỉ lưu người tạm dừng gần nhất, xem 4.4).

**Điều không được xảy ra** (dù chạy được vẫn là hỏng)
- Người chỉ có quyền xem nhìn thấy `expression` của job definition: `HTTP_CALL` để URL và **header (có thể là token)** trong đó.
- Lưu hoặc trả về body phản hồi HTTP của job (có thể chứa PII).
- Lần chạy kẹt ở trạng thái "đang chạy" vĩnh viễn sau khi pod chết.
- Đổi đường dẫn hay định dạng của API đang có (chỉ thêm trường, thêm endpoint).

## 3. Các hướng đã cân nhắc

| Hướng | Nội dung | Đánh đổi | Kết luận |
|---|---|---|---|
| 1 | Bổ sung backend vừa đủ (bảo mật, API đọc, ghi kết quả) rồi làm module console | Phải sửa cả hai repo; API cũ giữ nguyên nên ít rủi ro | **Chọn** |
| 2 | Chỉ làm frontend trên API hiện có, để gateway lo xác thực | Nhanh nhưng không có trạng thái/kết quả (đúng thứ cần), và nginx `/svc/job/` đi thẳng vào service không ai chặn | Loại |
| 3 | Chuẩn hoá service theo quy ước VSP trước rồi mới làm như hướng 1 | Sạch hơn nhưng dài gấp đôi, tính năng cần phải chờ | Tách thành việc sau |

## 4. Backend (`system-report-job`)

Giữ Clean Architecture của service: `domain` không import Spring/JPA/Quartz; controller chỉ gọi `usecase/ports/in`; schema đổi qua Flyway; spotless chạy ở `compile`.

### 4.1 Xác thực và phân quyền

Theo mẫu `vsp-file-platform` (`shared/security/SecurityConfig`):

- Thêm `spring-boot-starter-oauth2-resource-server`. `JwtDecoder` Nimbus, **ES256**, JWKS `${APP_JWKS_URI}` (mặc định `http://localhost:8081/t/ticket-staff/.well-known/jwks.json`), kiểm `iss` khi `${APP_JWT_ISSUER}` khác rỗng.
- Authorities = từng phần tử claim `perms`. `sub` phải là UUID (nếu không: 401) vì dùng làm người thao tác.
- Phân quyền theo path + method, còn lại `denyAll`:

| Endpoint | Quyền |
|---|---|
| `GET /api/tasks/**`, `GET /api/task-history/**` | `job.task.view` |
| `POST /api/tasks/start/{id}`, `POST /api/tasks/trigger-now/{id}`, `PUT /api/tasks/pause/{id}`, `PUT /api/tasks/resume/{id}` | `job.task.operate` |
| `POST /api/tasks`, `DELETE /api/tasks/{id}` | `job.task.manage` |
| `POST`/`PUT`/`DELETE /api/job-definitions/**` | `job.definition.manage` |
| `GET /api/company-pgp-key-configs/**` | `job.pgp_key.view` |
| `POST`/`PUT`/`DELETE /api/company-pgp-key-configs/**` | `job.pgp_key.manage` |
| `/actuator/health/**`, `/actuator/info`, `/actuator/prometheus` | công khai (như hiện tại) |
| `/v3/api-docs/**`, `/swagger-ui/**` | công khai chỉ ở profile `local`/`dev`; profile khác `denyAll` |

- 401/403 trả đúng khuôn `ApiResponse` lỗi đang dùng (mã mới trong `ErrorCode`, ví dụ `SRJ-401`, `SRJ-403`, thêm vào `statusFor`).
- Công tắc `app.security.enabled=false` (chạy máy dev không có identity): chỉ được bật cùng profile `local`/`dev`, nếu không service không khởi động; khi tắt, mọi request mang đủ quyền `job.*` với người thao tác giả `00000000-0000-0000-0000-000000000000`. Giống `app.admin-security.enabled` của file-platform.
- Không yêu cầu step-up (`auth_time`) cho thao tác vận hành: `JOB_OPERATOR` không phải vai trò nhạy cảm.

### 4.2 Ghi kết quả chạy

**Migration `V13__task_execution_result.sql`** (thêm cột vào `task_execution_history`):

| Cột | Kiểu | Ý nghĩa |
|---|---|---|
| `status` | `varchar(20) NOT NULL` | `RUNNING`, `SUCCEEDED`, `FAILED`, `SKIPPED`, `ABANDONED` (CHECK). Dòng cũ: `FAILED` nếu `exception_message` khác null, còn lại `SUCCEEDED` |
| `trigger_source` | `varchar(20) NOT NULL DEFAULT 'SCHEDULED'` | `SCHEDULED` hoặc `MANUAL` |
| `triggered_by` | `uuid` | `sub` của người bấm "chạy ngay"; null khi chạy theo lịch |
| `request_id` | `varchar(64)` | `requestId` trong MDC của lần chạy, để tra log |
| `instance_id` | `varchar(200)` | Quartz `schedulerInstanceId` của pod chạy |
| `result_summary` | `jsonb` | Tóm tắt kết quả theo loại job (4.3) |
| `error_type` | `varchar(255)` | Tên lớp exception gốc (cause sâu nhất) |
| `error_detail` | `text` | Stack trace, cắt tối đa 16 KiB |

Chỉ mục: `(task_id, start_time DESC)`, `(status, start_time DESC)`, `(start_time DESC)`. `exception_message` giữ nguyên (thông điệp ngắn).

**Vòng đời một lần chạy**
1. `QuartzJobListener.jobToBeExecuted`: **insert** dòng `RUNNING` (id mới, `start_time`, `trigger_source`/`triggered_by` lấy từ `JobDataMap` của trigger, `request_id`, `instance_id`); để id dòng vào context.
2. `JobAction` chạy và trả `JobResult` (4.3).
3. `jobWasExecuted`: **update** dòng đó: `end_time`, `status` (`SUCCEEDED`/`SKIPPED` theo `JobResult`, `FAILED` khi có exception), `result_summary`, `exception_message`, `error_type`, `error_detail`.
4. Khởi động service: dòng `RUNNING` có `instance_id` = instance hiện tại (pod chết giữa chừng rồi lên lại cùng id) chuyển `ABANDONED`. Thêm: dòng `RUNNING` có `start_time` cũ hơn `app.history.abandon-after` (mặc định 6 giờ, lớn hơn mọi timeout của action) chuyển `ABANDONED` bởi một job dọn chạy mỗi 15 phút. Cách này đúng cả khi chạy cluster.

Ghi lịch sử lỗi không được làm hỏng lần chạy: lỗi ghi chỉ log ERROR (như hiện tại).

**Chạy ngay ghi được người bấm**: `SchedulerGatewayPort.triggerNow(UUID taskId, UUID actorId)`; adapter đặt `triggerSource=MANUAL`, `triggeredBy=<actorId>` vào `JobDataMap` của trigger một lần. Controller lấy `actorId` từ `sub` của JWT.

### 4.3 `JobResult` theo loại job

`JobAction.execute` đổi từ `void` sang trả `JobResult` (record trong `domain/model`):

```java
public record JobResult(Outcome outcome, String message, Map<String, Object> summary) {
    public enum Outcome { SUCCEEDED, SKIPPED }
}
```

Lỗi vẫn báo bằng exception như hiện tại. `JobActionExecutorPort`, `ExecuteScheduledJobUseCase` trả `JobResult` theo; `ScheduledJobExecutor` để `JobResult` vào `context.setResult(...)` cho listener đọc.

| jobType | `summary` |
|---|---|
| `HTTP_CALL` | `httpStatus`, `method`, `host` (chỉ host, không path/query), `responseBytes`. **Không** lưu body. Bỏ luôn dòng log INFO in toàn bộ body hiện có, chỉ log status + số byte |
| Batch (`BANKING_EOD`, `BANK_SALARY_PAYROLL`, `EXPORT_USERS`) | `batchJobExecutionId`, `exitStatus`, và `steps`: mảng `{name, status, readCount, writeCount, skipCount, commitCount, rollbackCount}` lấy từ `JobExecution` mà `jobOperator.start(...)` trả về (action đã có sẵn đối tượng này) |
| `BANK_SALARY_PAYROLL` chưa tới ngày trả lương | `Outcome.SKIPPED`, `message` = lý do (ngày hôm nay, ngày trả lương đích) |
| `ECHO` và loại khác | `summary` rỗng; action tự bổ sung khi cần |

### 4.4 API đọc (chỉ thêm, không đổi đường dẫn cũ)

Mọi phản hồi vẫn bọc `ApiResponse`, phân trang `PageResponse` như hiện tại. Thời gian là ISO-8601 UTC.

**`GET /api/tasks/search?keyword=&state=&page=&size=&sort=`**: `TaskResponse` thêm trường (cũ giữ nguyên):
- `jobType`, `jobDescription` (từ definition, không có `expression`);
- `triggerType`, `cronExpression`, `intervalInSeconds`, `intervalInMinutes`, `intervalInDays`, `startingDailyAt`, `endingDailyAt`, `timezoneId`, `calendarName`;
- `state` (`NORMAL`, `PAUSED`, `ERROR`, `BLOCKED`, `COMPLETE`, `NONE` từ Quartz), `previousFireTime`, `nextFireTime`;
- `pausedBy`, `pausedAt` (migration thêm hai cột vào `tasks`, ghi khi pause, xoá khi resume);
- `lastRun`: `{id, status, startTime, durationMs}` hoặc null.
- Lọc `state` thực hiện sau khi lấy trạng thái từ Quartz (số task nhỏ, chấp nhận lọc trong bộ nhớ trên trang hiện tại — xem 7).

**`GET /api/tasks/{id}`**: `TaskDetailResponse` thêm các trường như trên. `jobDefinition.expression` chỉ có khi người gọi có `job.definition.manage`, ngược lại `null`.

**`GET /api/task-history/search?taskId=&taskName=&status=&triggerSource=&from=&to=&page=&size=`**: mặc định sắp xếp `startTime` giảm dần. `TaskExecutionHistoryResponse` thêm `status`, `triggerSource`, `triggeredBy`, `durationMs` (null khi `RUNNING`), `message` (từ `JobResult` hoặc `exception_message`). Không trả `error_detail`, `result_summary` ở danh sách.

**`GET /api/task-history/{id}`** (mới): toàn bộ trường của một lần chạy, gồm `resultSummary`, `errorType`, `errorDetail`, `requestId`, `instanceId`.

`triggeredBy`/`pausedBy` là UUID nhân viên; console tự hiển thị (bản đầu hiển thị UUID rút gọn, xem 7).

### 4.5 Kiểm thử

- `SecurityConfig`: test MockMvc cho từng dòng bảng 4.1 (không token 401, thiếu quyền 403, đúng quyền 2xx), `sub` không phải UUID 401, swagger bị chặn khi không phải `local`/`dev`, công tắc tắt bảo mật ngoài `local`/`dev` làm context không lên.
- Lịch sử: test Testcontainers cho vòng đời `RUNNING` → `SUCCEEDED`/`FAILED`/`SKIPPED`, chạy ngay ghi `MANUAL` + người bấm, dọn `ABANDONED`, backfill của migration.
- `HttpCallJobAction`: `summary` có `httpStatus`/`host`, không có body; 5xx → `FAILED`.
- Batch: `summary.steps` khớp số đọc/ghi của `JobExecution`.
- Ẩn `expression` khi thiếu `job.definition.manage`.

## 5. Frontend (`vsp-frontend`)

### 5.1 Package `@vsp/api-job`

Theo mẫu `@vsp/api-file`: `openapi/job.json` lấy từ `/v3/api-docs` của service (script `pull:api`, `gen:api` bằng `openapi-typescript`), `createJobClient(baseUrl, getToken)` gắn `Authorization: Bearer`, mở lớp bọc `ApiResponse` và ném lỗi có `status` + mã `SRJ-*`.

`config.json`: `apis.job` (production `/svc/job`, nginx đã có route `/svc/job/` → `VSP_JOB_UPSTREAM`). Thiếu cấu hình thì module hiện cảnh báo như `FileRoot`.

### 5.2 Module `job` của console

Theo mẫu module `file`: `modules/job/{index.tsx, JobRoot.tsx, api.ts, perms.ts, pages/, components/}`, đăng ký trong `modules/registry.ts`. Quyền: `JOB_PERMS = { taskView: 'job.task.view', taskOperate: 'job.task.operate' }`.

Nav "Job" (icon lịch): "Tasks" (`/job/tasks`), "Lịch sử chạy" (`/job/runs`), cả hai cần `job.task.view`.

**Tasks** (`/job/tasks`)
```
[Tìm theo tên........] [Trạng thái: Tất cả ▾]                         ⟳ tự làm mới 30s
Tên task          Loại job     Lịch                 Trạng thái   Lần chạy trước          Lần kế tiếp     
user-export       EXPORT_USERS 0 0 2 * * ? (02:00)  ● Đang chạy  ✔ 03/12 02:00 · 41s      04/12 02:00   [Chạy ngay][Tạm dừng]
banking-eod       BANKING_EOD  0 30 23 * * ?        ‖ Tạm dừng   ✖ 02/12 23:30 · lỗi      —             [Chạy ngay][Tiếp tục]
```
- Cột trạng thái: badge màu theo `state` (Tạm dừng kèm tooltip "bởi … lúc …"); lần chạy trước: icon theo `lastRun.status`, bấm vào mở chi tiết lần chạy.
- Nút thao tác chỉ hiện khi có `job.task.operate`; "Chạy ngay", "Tạm dừng" có hộp xác nhận; sau thao tác làm mới dòng, thông báo kết quả.
- Bấm tên task mở **Chi tiết task** (`/job/tasks/:id`): thông tin lịch đầy đủ, loại job + mô tả, (expression chỉ khi API trả), 20 lần chạy gần nhất (cùng bảng với Lịch sử chạy, lọc sẵn theo task).

**Lịch sử chạy** (`/job/runs`)
```
[Task ▾] [Trạng thái ▾] [Nguồn: Lịch/Thủ công ▾] [Từ ngày – Đến ngày]
Bắt đầu          Task         Trạng thái     Thời lượng  Nguồn            Thông điệp
03/12 02:00:01   user-export  ✔ Thành công   41s         Lịch
02/12 23:30:00   banking-eod  ✖ Lỗi          3s          Thủ công · a1b2…  Connection refused…
```
Lọc lưu trên URL (chia sẻ link được). Dòng `RUNNING` hiển thị thời gian đã chạy và tự làm mới.

**Chi tiết lần chạy** (`/job/runs/:id`)
- Đầu trang: task, trạng thái, bắt đầu/kết thúc/thời lượng, nguồn + người bấm, `requestId` (nút copy, để tra log), pod.
- "Kết quả": với `HTTP_CALL` hiện mã HTTP, method, host, số byte; với batch hiện `exitStatus` và bảng step (đọc/ghi/bỏ qua/commit/rollback); `SKIPPED` hiện lý do; loại khác hiện `resultSummary` dạng key–value.
- "Lỗi" (khi `FAILED`/`ABANDONED`): `errorType`, thông điệp, stack trace thu gọn được, nút copy.

### 5.3 Kiểm thử

Theo mẫu test của module `file` (vitest + testing-library, mock client): ẩn nút khi thiếu `job.task.operate`, xác nhận trước khi chạy ngay/tạm dừng, lọc lịch sử ghi lên URL, trang chi tiết hiển thị đúng cho `HTTP_CALL`, batch, `SKIPPED`, `FAILED`. `@vsp/api-job`: mở `ApiResponse`, gắn token, ném lỗi có mã.

## 6. Ràng buộc và rủi ro

- **Bật bảo mật là thay đổi phá vỡ cho người gọi hiện có**: mọi client đang gọi service không kèm JWT sẽ nhận 401. Hiện chỉ thấy `http/echo-job.http` (thủ công). Kiểm devops/compose trước khi bật ở môi trường chung.
- Swagger (dùng cho `pull:api`) chỉ mở ở `local`/`dev`: sinh client bằng service chạy local.
- Token nhân viên sống 15 phút và `perms` đọc từ token, nên thu hồi vai trò có hiệu lực trong ≤ 15 phút (giống các service khác).
- `CLAUDE.md` của service ghi package `com.corebanking.systemreportjob` và "Auth is out of scope", cả hai đã sai sau thay đổi này: sửa trong cùng commit.

## 7. Để người làm tự quyết

- Tên lớp, chỗ đặt `SecurityConfig` (gợi ý `infrastructure/security`), tên khoá cấu hình (`app.security.*`, `app.history.*`).
- Lọc `state` trong bộ nhớ hay đọc bảng `QRTZ_TRIGGERS`: chọn cách nào phân trang đúng; số task dự kiến dưới vài trăm.
- Hiển thị tên thay vì UUID cho `triggeredBy`/`pausedBy`: bản đầu hiển thị UUID rút gọn; nếu console đã có cách tra tên nhân viên (danh bạ identity) thì dùng.
- Chu kỳ tự làm mới, icon, màu badge theo bộ Mantine đang dùng.
