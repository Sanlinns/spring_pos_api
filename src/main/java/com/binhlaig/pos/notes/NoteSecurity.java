package com.binhlaig.pos.notes;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;
@Component
public class NoteSecurity implements WebMvcConfigurer {
 public static boolean isNotes(HttpServletRequest req) {
  String p=req.getRequestURI().substring(req.getContextPath().length());return p.equals("/api/notes")||p.startsWith("/api/notes/");
 }
 public static boolean isImages(HttpServletRequest req) {
  return isNotes(req) && req.getRequestURI().substring(req.getContextPath().length()).matches("/api/notes/[^/]+/images(?:/.*)?");
 }
 @Override public void addInterceptors(InterceptorRegistry registry) {
  registry.addInterceptor(new HandlerInterceptor() {
   @Override public boolean preHandle(HttpServletRequest req,HttpServletResponse res,Object handler) {
    res.setHeader("Cache-Control",isImages(req) ? "private, no-store" : "no-store, private");return true;
   }
  }).addPathPatterns("/api/notes","/api/notes/**");
 }
}
