package com.system.reportjob.shared.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class ErrorDetailsTest {

    @Test
    void truncatesToSixteenKibWithoutSplittingCodePoint() {
        String message = "Lỗi kết nối đường truyền ".repeat(1000);
        assertThat(message.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(20 * 1024);

        String detail = ErrorDetails.stackTrace(new IllegalStateException(message), 16384);

        byte[] bytes = detail.getBytes(StandardCharsets.UTF_8);
        assertThat(bytes.length).isLessThanOrEqualTo(16384).isGreaterThan(16000);
        assertThat(new String(bytes, StandardCharsets.UTF_8)).doesNotContain("�");
        assertThat(detail).startsWith("java.lang.IllegalStateException: Lỗi kết nối");
    }

    @Test
    void keepsShortStackTraceWhole() {
        String detail =
                ErrorDetails.stackTrace(new IllegalStateException("boom", new ConnectException("refused")), 16384);

        assertThat(detail).contains("IllegalStateException: boom").contains("Caused by: java.net.ConnectException");
    }

    @Test
    void rootCauseIsDeepest() {
        ConnectException deepest = new ConnectException("refused");
        Throwable top = new RuntimeException("top", new IllegalStateException("middle", deepest));

        assertThat(ErrorDetails.rootCause(top)).isSameAs(deepest);
        assertThat(ErrorDetails.rootCause(deepest)).isSameAs(deepest);
    }
}
