package com.binhlaig.pos.modules.sheet.security;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class PublicShareRateLimiterTest {
 @Test void limitsReadAndWriteSeparatelyByPeer() {
  var limiter=new PublicShareRateLimiter();
  for(int i=0;i<30;i++) assertThat(limiter.allow("a","PUT")).isTrue();
  assertThat(limiter.allow("a","PUT")).isFalse();
  assertThat(limiter.allow("b","PUT")).isTrue();
  for(int i=0;i<120;i++) assertThat(limiter.allow("a","GET")).isTrue();
  assertThat(limiter.allow("a","GET")).isFalse();
 }
}
