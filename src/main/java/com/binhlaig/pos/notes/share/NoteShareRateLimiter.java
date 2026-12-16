package com.binhlaig.pos.notes.share;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.sql.Timestamp;
import java.time.Instant;

/** Database-backed fixed windows, shared by all instances; keys never contain raw IPs or tokens. */
@Service
public class NoteShareRateLimiter {
    private final JdbcTemplate jdbc;
    private final int ipSubmissions,linkSubmissions,infoLimit,windowSeconds;
    public NoteShareRateLimiter(JdbcTemplate jdbc,
            @Value("${app.notes.public-share.ip-submissions-per-window:20}") int ipSubmissions,
            @Value("${app.notes.public-share.link-submissions-per-window:60}") int linkSubmissions,
            @Value("${app.notes.public-share.info-per-window:120}") int infoLimit,
            @Value("${app.notes.public-share.rate-window-seconds:60}") int windowSeconds) {
        if(ipSubmissions<1 || linkSubmissions<1 || infoLimit<1 || ipSubmissions>100000 || linkSubmissions>100000
                || infoLimit>100000 || windowSeconds<1 || windowSeconds>3600) throw new IllegalArgumentException("Invalid public note rate limits");
        this.jdbc=jdbc;this.ipSubmissions=ipSubmissions;this.linkSubmissions=linkSubmissions;this.infoLimit=infoLimit;this.windowSeconds=windowSeconds;
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void ip(String peer,boolean submission) {hit("ip:"+peer+":"+submission,submission?ipSubmissions:infoLimit);}
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void link(java.util.UUID id,boolean submission) {hit("link:"+id+":"+submission,submission?linkSubmissions:infoLimit);}
    private void hit(String identity,int limit) {
        Instant now=Instant.now();long window=now.getEpochSecond()/windowSeconds;
        Integer count=jdbc.queryForObject("""
                INSERT INTO note_share_rate_limits(bucket_key,window_start,hit_count,expires_at) VALUES (?,?,1,?)
                ON CONFLICT(bucket_key) DO UPDATE SET
                    hit_count=CASE WHEN note_share_rate_limits.window_start=EXCLUDED.window_start
                        THEN LEAST(note_share_rate_limits.hit_count,1000000)+1 ELSE 1 END,
                    window_start=EXCLUDED.window_start,expires_at=EXCLUDED.expires_at
                RETURNING hit_count
                """,Integer.class,NoteShareTokens.hash(identity),window,Timestamp.from(now.plusSeconds(windowSeconds*2L)));
        // This exception would roll back the counter increment. Existing rejected counts stay at the
        // configured cap, so all subsequent attempts remain denied until the window changes.
        if(count==null || count>limit) throw new NoteShareException(HttpStatus.TOO_MANY_REQUESTS,"RATE_LIMIT_EXCEEDED","Too many requests. Please try again later.");
    }
    @Scheduled(fixedDelay=60000,initialDelay=60000)
    public void removeExpired() {
        try {jdbc.update("DELETE FROM note_share_rate_limits WHERE expires_at < now()");}
        catch(RuntimeException ignored) { /* Database failure makes the public gate fail closed; retry next minute. */ }
    }
}
