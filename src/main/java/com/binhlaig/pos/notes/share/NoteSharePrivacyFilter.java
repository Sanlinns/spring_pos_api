package com.binhlaig.pos.notes.share;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** Suppress existing Tomcat access logs before CORS/authentication, including rejected token URLs. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE)
public class NoteSharePrivacyFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain) throws ServletException,IOException {
        if(NotePublicPaths.sensitive(req)) {
            req.setAttribute("sheetSensitiveRequest",Boolean.TRUE);
            res.setHeader("Cache-Control","private, no-store");
        }
        chain.doFilter(req,res);
    }
}
