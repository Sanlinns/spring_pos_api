package com.binhlaig.pos.notes.share;

import jakarta.servlet.ServletException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.*;
import org.springframework.web.multipart.*;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import jakarta.servlet.http.HttpServletRequest;

@Configuration(proxyBeanMethods=false)
public class NoteShareWebConfiguration {
    @Bean FilterRegistrationBean<NotePublicAccessFilter> notePublicFilterRegistration(NotePublicAccessFilter filter) {
        var registration=new FilterRegistrationBean<>(filter);registration.setEnabled(false);return registration;
    }
    @Bean(name="multipartResolver") StandardServletMultipartResolver multipartResolver(
            @Value("${app.notes.public-share.max-request-bytes:105906176}") long publicLimit) {
        return new StandardServletMultipartResolver() {
            @Override public MultipartHttpServletRequest resolveMultipart(HttpServletRequest request) throws MultipartException {
                long limit=NotePublicPaths.submission(request)?publicLimit:11L*1024*1024;
                if(request.getContentLengthLong()>limit) throw new MaxUploadSizeExceededException(limit);
                MultipartHttpServletRequest parsed=super.resolveMultipart(request);
                // Unknown-length/chunked bodies remain bounded by the servlet cap; enforce the
                // endpoint's aggregate part limit as well, retaining existing private upload limits.
                try {
                    long total=0;
                    for(var part:request.getParts()) {total+=part.getSize();if(total>limit) {super.cleanupMultipart(parsed);throw new MaxUploadSizeExceededException(limit);}}
                } catch(java.io.IOException | ServletException ex) {super.cleanupMultipart(parsed);throw new MultipartException("Invalid multipart request");}
                return parsed;
            }
        };
    }
}
