package com.binhlaig.pos.notes.share;
import jakarta.servlet.http.HttpServletRequest;
public final class NotePublicPaths {
    private NotePublicPaths() {}
    public static boolean publicPost(HttpServletRequest request) {
        String path=path(request);
        return "POST".equals(request.getMethod()) && (path.equals("/api/public/notes/info") || path.equals("/api/public/notes/submit"));
    }
    public static boolean submission(HttpServletRequest request) {
        return publicPost(request) && path(request).equals("/api/public/notes/submit");
    }
    private static String path(HttpServletRequest request) {
        String servlet=request.getServletPath();
        if(servlet!=null && !servlet.isEmpty()) return servlet;
        String raw=request.getRequestURI().substring(request.getContextPath().length());
        try {return org.springframework.web.util.UriUtils.decode(raw,java.nio.charset.StandardCharsets.UTF_8);}
        catch(IllegalArgumentException ex) {return raw;}
    }
    public static boolean sensitive(HttpServletRequest request) {
        String path=path(request);
        return path.equals("/api/notes/shares") || path.startsWith("/api/notes/shares/")
                || path.equals("/api/public/notes") || path.startsWith("/api/public/notes/");
    }
}
