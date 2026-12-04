package com.system.reportjob.shared.common;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Chi tiết lỗi để lưu vào lịch sử chạy: nguyên nhân gốc và stack trace đã cắt theo số byte UTF-8. */
public final class ErrorDetails {

    private ErrorDetails() {}

    /** Nguyên nhân sâu nhất trong chuỗi {@code getCause()} (dừng an toàn nếu chuỗi có vòng). */
    public static Throwable rootCause(Throwable throwable) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = throwable;
        while (current.getCause() != null && seen.add(current)) {
            current = current.getCause();
        }
        return current;
    }

    /** Stack trace đầy đủ, cắt còn tối đa {@code maxBytes} byte UTF-8 mà không cắt đôi một ký tự. */
    public static String stackTrace(Throwable throwable, int maxBytes) {
        StringWriter writer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(writer));
        return truncateUtf8(writer.toString(), maxBytes);
    }

    private static String truncateUtf8(String text, int maxBytes) {
        CharsetEncoder encoder = StandardCharsets.UTF_8
                .newEncoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        ByteBuffer out = ByteBuffer.allocate(maxBytes);
        CharBuffer in = CharBuffer.wrap(text);
        // encode dừng ở biên ký tự khi hết chỗ (OVERFLOW), nên không bao giờ ghi nửa code point
        encoder.encode(in, out, true);
        if (!in.hasRemaining()) {
            return text;
        }
        return text.substring(0, in.position());
    }
}
