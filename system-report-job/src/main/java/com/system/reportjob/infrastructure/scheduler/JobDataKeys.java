package com.system.reportjob.infrastructure.scheduler;

/** Khoá trong {@code JobDataMap} của trigger Quartz (giá trị luôn là String vì {@code useProperties=true}). */
public final class JobDataKeys {

    /** Nguồn chạy: {@code SCHEDULED} hoặc {@code MANUAL}; vắng = {@code SCHEDULED}. */
    public static final String TRIGGER_SOURCE = "triggerSource";

    /** UUID người bấm "chạy ngay"; chỉ có trên trigger một lần do {@code triggerNow} tạo. */
    public static final String TRIGGERED_BY = "triggeredBy";

    /**
     * Trace id ({@code X-Trace-Id}) của request API "chạy ngay": lần fire đó log cùng id với request, tra một id thấy
     * cả hai. Vắng (lịch tự chạy) = sinh id mới cho mỗi lần fire.
     */
    public static final String TRACE_ID = "traceId";

    private JobDataKeys() {}
}
