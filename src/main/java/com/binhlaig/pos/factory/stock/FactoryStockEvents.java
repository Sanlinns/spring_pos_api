package com.binhlaig.pos.factory.stock;

import com.binhlaig.pos.auth.AccountPrincipal;
import com.binhlaig.pos.auth.session.SessionStore;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.concurrent.atomic.*;

/** Shared PostgreSQL revisions are visible only after commit, independently of the serving API instance. */
@RequiredArgsConstructor
public class FactoryStockEvents {
 private final JdbcTemplate db;
 private final SessionStore sessions;

 static boolean matches(AccountPrincipal p,SessionStore.Session s) {
  return s.active() && s.id().equals(p.sessionId()) && s.shopId().equals(p.shopId())
    && s.accountId().equals(p.accountId()) && s.accountType().equals(p.accountType().name());
 }
 private boolean active(AccountPrincipal p) {return sessions.find(p.sessionId()).filter(s->matches(p,s)).isPresent();}
 long revision(long shop) {return db.queryForObject("select coalesce((select version from factory_stock_revisions where shop_id=?),0)",Long.class,shop);}

 public SseEmitter open(AccountPrincipal p) {
  if(!active(p))throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Active matching account session required");
  var emitter=new SseEmitter(30000L);var closed=new AtomicBoolean();var worker=new AtomicReference<Thread>();
  Runnable stop=()->{closed.set(true);var thread=worker.get();if(thread!=null)thread.interrupt();};
  emitter.onCompletion(stop);emitter.onTimeout(stop);emitter.onError(error->stop.run());
  var thread=Thread.ofVirtual().unstarted(()->{
   try {
    long cursor=revision(p.shopId());
    // Every connection/reconnection refreshes balances, even if Last-Event-ID is missing, stale or ahead.
    emitter.send(SseEmitter.event().id(Long.toString(cursor)).name("refresh").reconnectTime(1000).data(java.util.Map.of("fullRefresh",true)));
    for(int n=0;n<25 && !closed.get();n++) {
     if(!active(p))break;
     long latest=revision(p.shopId());
     if(latest!=cursor){cursor=latest;emitter.send(SseEmitter.event().id(Long.toString(cursor)).name("stock-change").data(java.util.Map.of("refetch",true)));}
     else emitter.send(SseEmitter.event().comment("heartbeat"));
     Thread.sleep(1000);
    }
    emitter.complete();
   }catch(InterruptedException disconnected){Thread.currentThread().interrupt();emitter.complete();}
   catch(Exception failure){emitter.completeWithError(failure);}
  });
  worker.set(thread);thread.start();return emitter;
 }
}
