package com.binhlaig.pos.calendar;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;

/** Same JSON envelope as controller advice, including failures before MVC dispatch. */
public final class CalendarEntrySecurityError {
    private static final ObjectMapper JSON = new ObjectMapper();
    private CalendarEntrySecurityError() {}
    public static void unauthorized(HttpServletRequest request, HttpServletResponse response,
            String code, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        JSON.writeValue(response.getWriter(), Map.of("timestamp", Instant.now().toString(),
                "error", code, "message", message, "path", request.getRequestURI()));
    }
}
