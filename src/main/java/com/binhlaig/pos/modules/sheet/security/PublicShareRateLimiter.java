package com.binhlaig.pos.modules.sheet.security;
import java.util.*;
/** Bounded per-process fixed-window limiter. Only the socket peer is trusted. */
final class PublicShareRateLimiter {
 private record Bucket(long window,int count) {}
 private final Map<String,Bucket> buckets=new HashMap<>();
 synchronized boolean allow(String peer,String method) {
  long window=System.nanoTime()/60_000_000_000L;
  String key=peer+":"+method;
  Bucket old=buckets.get(key);
  if(old==null || old.window()!=window) {
   if(buckets.size()>=10000) buckets.entrySet().removeIf(e->e.getValue().window()!=window);
   if(buckets.size()>=10000 && old==null) return false;
   buckets.put(key,new Bucket(window,1));return true;
  }
  if(old.count()>=(method.equals("PUT")?30:120)) return false;
  buckets.put(key,new Bucket(window,old.count()+1));return true;
 }
}
