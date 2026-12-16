package com.binhlaig.pos.notes.share;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.*;

/** Runs before multipart parsing. A share capability never authenticates private endpoints. */
@Component
public class NotePublicAccessFilter extends OncePerRequestFilter {
    private final ObjectProvider<NoteShareService> shares;
    private final ObjectProvider<NoteShareRateLimiter> limits;
    private final ObjectMapper json;
    private final Set<String> origins;
    private final long maxRequest;
    private final int retrySeconds;
    public NotePublicAccessFilter(ObjectProvider<NoteShareService> shares,ObjectProvider<NoteShareRateLimiter> limits,ObjectMapper json,
            @Value("${app.cors.allowed-origins:}") String origins,
            @Value("${app.notes.public-share.max-request-bytes:105906176}") long maxRequest,
            @Value("${app.notes.public-share.rate-window-seconds:60}") int retrySeconds) {
        if(maxRequest<1024 || maxRequest>105906176) throw new IllegalArgumentException("Invalid public note request size limit");
        this.shares=shares;this.limits=limits;this.json=json;this.maxRequest=maxRequest;this.retrySeconds=retrySeconds;
        this.origins=new HashSet<>();Arrays.stream(origins.split(",")).map(String::strip).filter(v->!v.isBlank() && !v.equals("*") && !v.equals("null")).forEach(this.origins::add);
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {return !NotePublicPaths.publicPost(request);}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        response.setHeader("Cache-Control","private, no-store");response.setHeader("X-Content-Type-Options","nosniff");
        try {
            if(!origins.contains(request.getHeader("Origin"))) throw NoteShareException.forbidden();
            boolean submission=NotePublicPaths.submission(request);
            if(request.getContentLengthLong()>(submission?maxRequest:1024)) throw PublicNotePayload.tooLarge();
            limits.getObject().ip(request.getRemoteAddr(),submission); // Never reads X-Forwarded-For or Forwarded.
            if(request.getQueryString()!=null) throw NoteShareException.invalid();
            var headers=request.getHeaders("X-Note-Share-Token");
            if(headers==null || !headers.hasMoreElements()) throw NoteShareException.invalid();
            String token=headers.nextElement();if(headers.hasMoreElements()) throw NoteShareException.invalid();
            var link=shares.getObject().resolve(token);
            limits.getObject().link(link.id,submission);
        } catch(NoteShareException ex) {reject(response,ex.status.value(),ex.code,ex.getMessage());return;}
        catch(RuntimeException ex) {reject(response,500,"PUBLIC_NOTE_SUBMISSION_FAILED","Unable to process note submission.");return;}
        chain.doFilter(request,response);
    }
    private void reject(HttpServletResponse response,int status,String code,String message) throws IOException {
        response.setStatus(status);response.setContentType("application/json");response.setCharacterEncoding("UTF-8");
        if(status==429) response.setHeader("Retry-After",Integer.toString(retrySeconds));
        json.writeValue(response.getOutputStream(),NoteShareErrors.body(status,code,message));
    }
}
