# Cấu hình job trên Platform Console — Thiết kế

**Ngày:** 2026-12-07
**Liên quan:** `2026-12-03-job-operations-console-design.md` (màn vận hành đã làm xong: xem task, chạy ngay, tạm dừng/tiếp tục, lịch sử chạy).
**Repo:** backend `vsp-job-quartz/system-report-job`, frontend `vsp-frontend` (`platform/console/src/modules/job`, `packages/api-job`).

## 1. Bối cảnh và lý do

Hiện console chỉ **vận hành** task đã có. Muốn tạo task, đổi giờ chạy hay tạo "việc cần chạy" (Job Definition) thì phải gọi API tay (Swagger/curl). Backend đã có `POST /api/tasks`, `POST/PUT/DELETE /api/job-definitions` nhưng thiếu API danh sách definition, thiếu API sửa task, và tạo task không tự lên lịch (phải gọi thêm `POST /api/tasks/start/{id}`).

**Người dùng:** quản trị viên IT. Nghiệp vụ gửi yêu cầu qua email ("chạy báo cáo X lúc 8h sáng thứ Hai hằng tuần"), IT dịch yêu cầu đó thành cấu hình trên console. Họ đọc được cron và JSON.

**Rủi ro chính cần chặn:** dịch sai yêu cầu (lệch giờ, lệch múi giờ, sai cú pháp cron Quartz) mà chỉ phát hiện khi job chạy sai; và thao tác hỏng giữa chừng để lại dữ liệu dở dang (definition mồ côi, task đã lưu nhưng không chạy).

## 2. Mục tiêu, ngoài phạm vi, điều không được xảy ra

**Mục tiêu**
1. IT tạo task trên console bằng **một form gộp**: chọn Job Definition có sẵn hoặc tạo mới ngay trong form, cấu hình lịch theo kiểu trigger, chọn kích hoạt ngay.
2. Trước khi lưu, IT thấy **5 lần chạy kế tiếp** tính bằng chính Quartz, theo múi giờ đã chọn, để đối chiếu với email.
3. IT sửa lịch/thông tin task đã có mà không phải xoá tạo lại; lịch sử chạy giữ nguyên.
4. Trang chi tiết task có nút **Chạy ngay · Tạm dừng/Tiếp tục · Sửa · Xoá**.
5. Màn **Job Definitions**: danh sách, sửa, xoá.

**Ngoài phạm vi**
- Bộ chọn lịch kiểu "giao diện cho người không rành kỹ thuật" (chọn thứ/giờ bằng click). IT nhập cron/interval trực tiếp.
- Form riêng từng trường cho expression theo `jobType` (chỉ có ô JSON + mẫu điền sẵn).
- Quản lý Quartz Calendar (`calendarName`, vd `bankHolidays`): form không hiển thị; khi sửa task, giá trị hiện có được giữ nguyên.
- Đổi Job Definition của task đã tạo.
- Nhân bản (clone) task, nhập/xuất cấu hình, phê duyệt hai người.

**Điều không được xảy ra**
- Một lần bấm "Lưu" thất bại vì dữ liệu sai mà vẫn để lại definition hoặc task trong DB.
- Xem trước lịch khác với lịch Quartz thực tế chạy.
- Task đang tạm dừng tự chạy lại sau khi sửa lịch.
- Người không có `job.definition.manage` thấy hoặc ghi `expression`.

## 3. Các phương án đã cân nhắc

**Bố cục màn hình**
- **A. Form gộp (đã chọn):** form tạo task cho chọn definition có sẵn hoặc tạo mới tại chỗ; vẫn có màn danh sách Job Definitions để sửa/xoá. Hợp với thực tế 1 email ≈ 1 job mới.
- B. Hai màn tách riêng, task chọn definition qua dropdown: rõ ràng nhưng job mới phải đi qua hai màn.

**Cách gửi lên backend**
- 1. Frontend gọi lần lượt 3 API có sẵn (tạo definition → tạo task → start): ít sửa backend, nhưng hỏng giữa chừng để lại rác; xoá bù từ trình duyệt không chắc chạy (đóng tab).
- **2. Backend nhận cả gói trong một lời gọi (đã chọn):** `POST /api/tasks` nhận thêm definition tạo mới tại chỗ và `startNow`. Backend kiểm tra mọi thứ trước khi ghi, lưu definition + task cùng một transaction JPA, rồi lên lịch Quartz.

**Xem trước lịch**: tính ở backend bằng `QuartzTriggerFactory` (cùng code tạo trigger thật). Không dùng thư viện cron JS vì cron Quartz có trường giây, `?`, `L`, `W`, `#` mà thư viện JS thường hiểu khác.

## 4. Backend

### 4.0 Múi giờ và mốc bắt đầu của trigger (quyết định của người dùng: phương án a cho cả hai)

Hiện trạng trong `QuartzTriggerFactory.build`: `timezoneId` chỉ áp cho `CRON` (rỗng → `UTC`); `DAILY_TIME_INTERVAL` và `CALENDAR_INTERVAL` tính theo múi giờ mặc định của JVM (không cấu hình → thường UTC trong container); mọi trigger `startAt(new Date())` nên `SIMPLE`/`CALENDAR_INTERVAL` bám vào thời điểm bấm Lưu.

**Múi giờ áp cho mọi kiểu có khái niệm giờ trong ngày:**
- `DAILY_TIME_INTERVAL`: `DailyTimeIntervalScheduleBuilder.inTimeZone(...)`.
- `CALENDAR_INTERVAL`: `CalendarIntervalScheduleBuilder.inTimeZone(...)`.
- `SIMPLE`: không có khái niệm giờ trong ngày; múi giờ chỉ dùng để hiểu ô "Bắt đầu từ" và hiển thị.
- `timezoneId` rỗng vẫn nghĩa là `UTC` cho mọi kiểu (giữ hành vi task cũ, không đổi `DEFAULT_TIMEZONE_ID`).
- Task đang chạy không bị ảnh hưởng: trigger cũ nằm trong bảng `QRTZ_*`, chỉ được dựng lại khi task được tạo/sửa lịch/`start`. Ghi chú trong release note: task `DAILY_TIME_INTERVAL`/`CALENDAR_INTERVAL` cũ có `timezoneId` khác rỗng sẽ đổi giờ chạy khi được sửa lịch hoặc `start` lại.

**Sửa đổi khi triển khai (2026-12-07):** Quartz 2.5.2 không có API múi giờ cho `DailyTimeIntervalTrigger` (builder và impl đều dùng múi giờ mặc định của JVM, persistence không lưu zone). Do đó:
- `DAILY_TIME_INTERVAL` chạy theo **múi giờ server** (`ZoneId.systemDefault()`), factory không áp `timezoneId` cho kiểu này.
- Khi tạo/sửa/xem trước task `DAILY_TIME_INTERVAL` mà `timezoneId` khác rỗng và khác múi giờ server (so `ZoneId.of(id).normalized()` hoặc quy tắc bằng nhau) → 400 `validation.error`: `"DAILY_TIME_INTERVAL chạy theo múi giờ server (<zone>); dùng CRON nếu cần múi giờ khác"`. Không kiểm trong constructor domain (để task cũ vẫn đọc được).
- `POST /api/tasks/schedule-preview` trả thêm `effectiveTimezoneId` (múi giờ thực sự dùng để tính: server zone cho DAILY_TIME_INTERVAL, `timezoneId` hoặc `UTC` cho kiểu khác). UI hiển thị mốc theo `effectiveTimezoneId`; với DAILY_TIME_INTERVAL ô múi giờ bị khoá ở giá trị này.

**Mốc bắt đầu `startAt` (tuỳ chọn) cho `SIMPLE` và `CALENDAR_INTERVAL`:**
- Thêm field `startAt` (`LocalDateTime`, giờ địa phương theo `timezoneId` của task) vào record `Simple` và `CalendarInterval`; null = bắt đầu ngay (hành vi cũ).
- Migration `V15__task_trigger_start_at.sql`: thêm cột `start_at timestamp NULL` vào `tasks`. Không sửa migration cũ.
- Factory: có `startAt` → quy đổi sang `Instant` theo múi giờ task rồi `startAt(...)`. Nếu mốc đó đã qua: `SIMPLE` dùng misfire mặc định hiện tại; `CALENDAR_INTERVAL` vẫn neo giờ trong ngày theo mốc (Quartz tự tính lần kế tiếp ≥ bây giờ) — test cụ thể ở mục 6.
- Request tạo/sửa/preview thêm `startAt` (chuỗi `yyyy-MM-ddTHH:mm:ss`, không kèm offset). `TaskOverviewResponse` trả thêm `startAt`.
- Không áp `startAt` cho `CRON` và `DAILY_TIME_INTERVAL` (đã có giờ cố định).

### 4.1 `POST /api/tasks` mở rộng (quyền `job.task.manage`)

`CreateTaskRequest` thêm:
- `newJobDefinition` (object, tuỳ chọn): `{ jobType, expression, description }`. Đúng một trong `jobDefinitionId` / `newJobDefinition` phải có, ngược lại 400 `validation.error`. Bỏ `@NotNull` khỏi `jobDefinitionId`.
- `startNow` (boolean, mặc định `false` để client cũ giữ hành vi cũ; console luôn gửi giá trị rõ ràng).

Khi có `newJobDefinition`, controller kiểm tra thêm quyền `job.definition.manage` (`CurrentActor.has`), thiếu → 403.

Thứ tự xử lý trong use case:
1. **Kiểm tra trước khi ghi:** dựng `TriggerDefinition` (compact constructor), kiểm cron (`@ValidCron` / `CronExpression.isValidExpression`), `timezoneId` hợp lệ (`ZoneId.of`), `expression` là JSON hợp lệ khi có, `jobType` có `JobAction` khớp (thêm `JobActionExecutorPort.supports(String jobType)`; `jobType` lạ → 400 lỗi mới `job_type.unknown`). Gọi thử dựng trigger Quartz để bắt mọi lỗi cấu hình trước khi ghi DB (mục 4.3 dùng chung).
2. **Ghi DB:** lưu definition (nếu mới) và task trong **một** transaction JPA. Transaction này nằm ở tầng persistence (một method adapter mới, vd `TaskRepositoryPort.saveWithNewDefinition(task, definition)`), **không** bọc use case — theo CLAUDE.md, caller của Quartz adapter không được nằm trong transaction.
3. **Lên lịch** (khi `startNow=true`): `schedulerGatewayPort.scheduleTask(task)` — transaction Quartz riêng. Nếu bước này lỗi: task và definition **vẫn được lưu**, response 200 với `data.task` và `data.scheduled=false`, `data.scheduleError` (thông điệp ngắn). Console hiện cảnh báo "Đã tạo nhưng chưa kích hoạt" + nút Kích hoạt.

Response: `ApiResponse<CreateTaskResponse>` gồm `task` (như `TaskResponse` hiện có), `jobDefinitionId`, `scheduled` (boolean), `scheduleError` (string|null). Đây là thay đổi kiểu `data` của endpoint hiện có; chấp nhận được vì console là client duy nhất của endpoint này — builder kiểm lại bằng grep trong `vsp-frontend` trước khi đổi; nếu có client khác thì giữ trường cũ ở cấp ngoài.

### 4.2 `PUT /api/tasks/{id}` mới (quyền `job.task.manage`)

Body `UpdateTaskRequest`: `name`, `group`, `triggerType` + các trường lịch như `CreateTaskRequest`, `timezoneId`, `priority`, `description`. Không có `jobDefinitionId` (không đổi definition). `calendarName` không nằm trong body: giữ giá trị đang lưu.

Xử lý:
1. Kiểm tra như 4.1 bước 1; task không tồn tại → 404 `task.not_found`.
2. Lưu task (JPA).
3. **Chỉ dựng lại trigger khi phần lịch đổi** (so `TriggerDefinition` + `timezoneId` cũ và mới bằng `equals` của record). Đổi tên/mô tả/ưu tiên/nhóm thì không đụng trigger, để không reset số lần lặp của `SIMPLE` hay dời mốc của `CALENDAR_INTERVAL`. Riêng `taskName` trong JobDataMap: cập nhật khi đổi tên (không cần dựng lại trigger; builder chọn cách, vd `addJob(..., replace=true)` giữ nguyên trigger).
4. Nếu phần lịch đổi và task đang có trong Quartz (`getTriggerState != NONE`): thay trigger bằng trigger mới (`SchedulerGatewayPort.rescheduleTask(task)` mới, `@Transactional`, dùng `scheduler.rescheduleJob` hoặc `scheduleJob(..., replace=true)`; cập nhật luôn `taskName` trong JobDataMap). **Nếu trước đó đang `PAUSED` thì trigger mới cũng phải ở trạng thái tạm dừng** (pause trong cùng transaction Quartz, trước khi commit, để scheduler không kịp fire); `paused_by/paused_at` giữ nguyên.
5. Task chưa lên lịch (`NONE`) thì chỉ lưu DB, không tự lên lịch.

Response: `TaskOverviewResponse` của task sau khi sửa.

### 4.3 `POST /api/tasks/schedule-preview` mới (quyền `job.task.manage`)

Body: `triggerType` + các trường lịch + `timezoneId` (cùng dạng với phần lịch của `CreateTaskRequest`), `count` (mặc định 5, tối đa 20).
Response: `{ fireTimes: Instant[] }` — các lần fire kế tiếp tính từ "bây giờ" (lấy từ `Clock` để test được), dùng `TriggerUtils.computeFireTimes` trên trigger dựng bởi `QuartzTriggerFactory`. Dữ liệu sai → 400 với mã lỗi như khi tạo (`cron.invalid`, `validation.error`) và message chỉ ra trường sai. Không ghi gì.

Bỏ qua `calendarName` khi xem trước (ngoài phạm vi). Builder ghi chú trên UI nếu task đang gắn calendar: "Chưa tính ngày nghỉ theo lịch <calendarName>".

### 4.4 `GET /api/job-definitions` mới (quyền `job.task.manage` hoặc `job.definition.manage`)

Tham số: `keyword` (khớp `jobType`/`description`), `jobType`, phân trang chuẩn (`page`, `size`, mặc định sắp xếp ngày tạo giảm dần nếu entity có, không thì `jobType`).
Mỗi phần tử: `id`, `jobType`, `description`, `expression` (**null** khi người gọi thiếu `job.definition.manage`), `taskCount` (số task đang dùng).

Thêm `GET /api/job-definitions/{id}` (cùng quy tắc ẩn `expression`) để form sửa definition tải dữ liệu.

Thêm `GET /api/job-definitions/job-types` (cùng quyền): danh sách `jobType` đăng ký trong `JobActionRegistry` kèm mẫu expression (`{ jobType, sampleExpression }`). Mẫu do từng `JobAction` cung cấp (method default trong interface `JobAction`, trả `"{}"` nếu không override) — thêm job type mới vẫn chỉ cần thêm bean. Mẫu không chứa giá trị thật (token, URL nội bộ).

### 4.5 Phân quyền (`SecurityConfig`)

Thêm vào ma trận, giữ nguyên các dòng cũ:

| Method + path | Quyền |
|---|---|
| `POST /api/tasks` | `job.task.manage` (+ `job.definition.manage` khi có `newJobDefinition`, kiểm ở controller) |
| `PUT /api/tasks/{id}` | `job.task.manage` |
| `POST /api/tasks/schedule-preview` | `job.task.manage` |
| `GET /api/job-definitions`, `/{id}`, `/job-types` | `job.task.manage` hoặc `job.definition.manage` |

Chú ý thứ tự matcher: `PUT /api/tasks/pause/**`, `/resume/**` (operate) phải khớp trước `PUT /api/tasks/{id}` (manage); `POST /api/tasks/schedule-preview` phải khớp trước mọi pattern `POST /api/tasks/**` khác.

### 4.6 Lỗi mới

`ErrorCode.JOB_TYPE_UNKNOWN("job_type.unknown")` → 400; thêm vào `GlobalExceptionHandler.statusFor` và file i18n. Không cần migration Flyway (không đổi schema), trừ khi builder thấy cần cột ngày tạo cho sắp xếp definition — khi đó thêm migration mới, không sửa migration cũ.

## 5. Frontend (`vsp-frontend`)

Regenerate `@vsp/api-job` từ OpenAPI mới (lệnh trong CLAUDE.md của service). `JOB_PERMS` thêm `taskManage: 'job.task.manage'`.

### 5.1 Route mới

| Path | Quyền |
|---|---|
| `/job/tasks/new` | `job.task.manage` |
| `/job/tasks/:id/edit` | `job.task.manage` |
| `/job/definitions` | `job.definition.manage` |

Nav thêm mục "Job Definitions" (ẩn khi thiếu quyền).

### 5.2 Danh sách Tasks
Nút **+ Tạo task** ở `PageHeader`, chỉ hiện khi có `job.task.manage`.

### 5.3 Form Tạo / Sửa task

```
Tên task [__________]   Nhóm [________]   Ưu tiên [5]
Mô tả    [_____________________________________]
── Việc cần chạy ───────────────────────────────
(•) Chọn có sẵn  [HTTP_CALL · Gửi báo cáo ngày ▾]
( ) Tạo mới      Loại job [HTTP_CALL ▾]  Mô tả [____]
                 Expression { mẫu JSON điền sẵn theo loại }
── Lịch chạy ───────────────────────────────────
Kiểu [Cron ▾]   Cron [0 0 8 ? * MON]   Múi giờ [Asia/Ho_Chi_Minh ▾]
5 lần chạy kế tiếp: T2 14/12 08:00 · T2 21/12 08:00 · …
[x] Kích hoạt ngay                          [Huỷ] [Lưu]
```

- **Việc cần chạy:** dropdown tìm kiếm gọi `GET /api/job-definitions`, nhãn `jobType · description`. Lựa chọn "Tạo mới" chỉ hiện khi có `job.definition.manage`. Chọn loại job thì điền mẫu từ `/job-types` vào ô Expression (chỉ khi ô đang trống hoặc chưa sửa; nếu đã sửa thì hỏi trước khi ghi đè). Ô Expression dùng textarea font mono, kiểm JSON parse được trước khi gửi, báo lỗi ngay dưới ô. Ở chế độ Sửa, phần này chỉ hiển thị (không đổi được).
- **Lịch chạy** đổi ô theo kiểu:
  - `CRON`: ô cron (gợi ý định dạng Quartz 6–7 trường có giây).
  - `SIMPLE`: chu kỳ (giây), số lần lặp (`-1` = lặp mãi — builder kiểm `QuartzTriggerFactory` hiện hiểu giá trị nào là "mãi mãi" và ghi đúng nhãn), **Bắt đầu từ** (ngày giờ, tuỳ chọn; trống = ngay khi lưu).
  - `CALENDAR_INTERVAL`: số ngày, **Bắt đầu từ** (tuỳ chọn; gợi ý dưới ô: "đặt giờ ở đây để chạy cố định giờ đó mỗi N ngày").
  - `DAILY_TIME_INTERVAL`: giờ bắt đầu, giờ kết thúc, chu kỳ (phút).
  - Múi giờ: Select tìm kiếm, hiện cho mọi kiểu. Chế độ Tạo mặc định `Asia/Ho_Chi_Minh`. Chế độ Sửa hiện đúng giá trị đang lưu; nếu task cũ để trống thì hiện **`UTC`** (là giờ nó đang chạy thật) và gửi `UTC` rõ ràng khi lưu — không tự điền giờ VN, tránh dời task 7 tiếng khi chỉ bấm Lưu.
- **Xem trước:** gọi `schedule-preview` khi các trường lịch hợp lệ, debounce ~400 ms. Hiện 5 mốc theo múi giờ đã chọn **và** ghi rõ tên múi giờ. Lỗi 400 → hiện message dưới phần Lịch, không chặn nhập.
- **Kích hoạt ngay:** checkbox, mặc định bật; chỉ có ở chế độ Tạo.
- **Lưu (Tạo):** một lời gọi `POST /api/tasks`. Thành công → chuyển tới chi tiết task, thông báo xanh. `scheduled=false` → vẫn chuyển tới chi tiết, thông báo vàng "Đã tạo nhưng chưa kích hoạt: <scheduleError>"; trang chi tiết có nút Kích hoạt (gọi `start`).
- **Lưu (Sửa):** `PUT /api/tasks/{id}`, thành công → về chi tiết task.
- Lỗi 400/403/409 → `ProblemAlert` trên form, giữ nguyên dữ liệu đã nhập.

### 5.4 Chi tiết task
Hàng nút cạnh tiêu đề, ẩn theo quyền:
- `job.task.operate`: **Chạy ngay**, **Tạm dừng** (khi không `PAUSED`) / **Tiếp tục** (khi `PAUSED`), **Kích hoạt** (khi `state = NONE`, gọi `start`). Dùng chung logic xác nhận + thông báo với `TasksPage` — tách hook `useTaskActions` dùng cho cả hai trang, không chép code.
- `job.task.manage`: **Sửa** (tới `/edit`), **Xoá** (xác nhận gõ tên task, gọi `DELETE /api/tasks/{id}`, xong về danh sách).

### 5.5 Job Definitions (`/job/definitions`)
Bảng: Loại job, Mô tả, Số task đang dùng; ô tìm kiếm `keyword`, lọc `jobType`. Hành động mỗi dòng: **Sửa** (modal: loại job, mô tả, expression JSON — như phần "Tạo mới" của form task), **Xoá** (vô hiệu khi `taskCount > 0`, tooltip "Đang dùng bởi N task"; backend vẫn trả 409 `job_definition.in_use` nếu có race). Không có nút tạo riêng ở đây (tạo qua form task) — builder có thể thêm nếu rẻ, ghi rõ là lựa chọn của builder.

## 6. Kiểm thử

**Backend**
- Use case: tạo với `newJobDefinition` + `startNow`; `jobType` lạ → không ghi gì; cron sai → không ghi gì; Quartz lỗi khi lên lịch → task còn, `scheduled=false`.
- Persistence (Testcontainers): lưu definition + task cùng transaction, task lỗi constraint thì definition cũng không còn.
- Scheduler (Testcontainers): sửa lịch task đang `PAUSED` → vẫn `PAUSED`, `nextFireTime` theo lịch mới, không fire trong lúc sửa; sửa task `NONE` → vẫn `NONE`.
- Preview: cron `0 0 8 ? * MON` múi giờ `Asia/Ho_Chi_Minh` với `Clock` cố định → đúng 5 mốc; `DAILY_TIME_INTERVAL` và `SIMPLE` mỗi loại một case.
- Múi giờ: `DAILY_TIME_INTERVAL` 08:00–17:30 với `Asia/Ho_Chi_Minh` → mốc đầu là 01:00Z; `CALENDAR_INTERVAL` 2 ngày, `startAt` 08:00 VN → các mốc đều 08:00 VN; `timezoneId` rỗng → UTC như cũ. Kiểm cả khi JVM default timezone khác UTC (đặt tạm trong test) để chắc factory không còn phụ thuộc giờ server.
- `startAt`: có `startAt` trong tương lai → mốc đầu đúng bằng nó; `startAt` đã qua với `CALENDAR_INTERVAL` → mốc kế tiếp vẫn đúng giờ trong ngày của `startAt`.
- Sửa task chỉ đổi tên/mô tả → trigger không bị dựng lại (`SIMPLE` giữ số lần đã chạy, `nextFireTime` không đổi).
- `SecurityConfigTest`: thêm các dòng ma trận mục 4.5, gồm `PUT /api/tasks/pause/{id}` với chỉ `operate` vẫn 200, `PUT /api/tasks/{id}` với chỉ `operate` → 403; `POST /api/tasks` có `newJobDefinition` mà thiếu `definition.manage` → 403; `GET /api/job-definitions` thiếu `definition.manage` → `expression` null.

**Frontend** (vitest + testing-library, theo mẫu test sẵn có của module)
- Nút Tạo/Sửa/Xoá/Tạm dừng/Tiếp tục ẩn đúng theo quyền trên cả danh sách và chi tiết.
- Đổi kiểu trigger đổi đúng ô nhập; xem trước hiển thị mốc và tên múi giờ; lỗi preview hiện dưới phần Lịch.
- Không có `definition.manage` → không thấy lựa chọn "Tạo mới".
- `scheduled=false` → thông báo vàng và nút Kích hoạt trên chi tiết.
- Expression JSON sai → không gửi request.
- Xoá definition đang được dùng → nút bị vô hiệu.

## 7. Các quyết định do người viết thiết kế tự chốt (người dùng kiểm lại khi đọc)

- `startNow` mặc định `false` ở API để client cũ giữ hành vi; console luôn gửi rõ.
- Preview bỏ qua `calendarName`.
- Sửa task chỉ dựng lại trigger khi phần lịch đổi (4.2).
- Form Sửa hiện `UTC` cho task cũ không có múi giờ (5.3).
- `GET /api/job-definitions` mở cho cả `job.task.manage` để dropdown trong form task hoạt động, `expression` ẩn khi thiếu `job.definition.manage`.

## 8. Để builder tự quyết

- Tên class/method cụ thể, cách tách DTO.
- Cách lưu definition + task cùng transaction (method adapter mới hay `TransactionTemplate` trong adapter) miễn là không bọc use case.
- Cách hiển thị mốc thời gian (định dạng dùng `format.ts` hiện có).
- Thêm nút "Tạo definition" độc lập trên màn Job Definitions hay không.
- Cập nhật `CLAUDE.md` của service (bảng quyền, endpoint mới) và OpenAPI JSON trong `docs/superpowers/specs/job-api-docs.json`.
