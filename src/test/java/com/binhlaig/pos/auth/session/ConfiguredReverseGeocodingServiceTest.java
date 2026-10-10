package com.binhlaig.pos.auth.session;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.assertThat;
class ConfiguredReverseGeocodingServiceTest {
    @Test void disabledProviderSafelyReturnsEmpty() {
        assertThat(new ConfiguredReverseGeocodingService("","","POS-Test",100,new ObjectMapper()).reverse(1,2)).isEmpty();
    }
    @Test void readsAddressAndHandlesHttpFailure() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/reverse", exchange -> {
            byte[] body = "{\"address\":{\"country\":\"Japan\",\"state\":\"Tokyo\",\"city\":\"Tokyo\",\"suburb\":\"Shinjuku\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length); exchange.getResponseBody().write(body); exchange.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var service = new ConfiguredReverseGeocodingService(url+"/reverse","","POS-Test",1200,new ObjectMapper());
            assertThat(service.reverse(35,139)).contains(new ReverseGeocodingService.Address("Japan","Tokyo","Tokyo","Shinjuku"));
            assertThat(new ConfiguredReverseGeocodingService(url+"/missing","","POS-Test",200,new ObjectMapper()).reverse(1,2)).isEmpty();
        } finally { server.stop(0); }
    }
    @Test void timeoutIsBoundedAndDoesNotThrow() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/slow", exchange -> {
            try { Thread.sleep(500); exchange.sendResponseHeaders(503,-1); }
            catch (Exception ignored) {} finally { exchange.close(); }
        });
        server.start();
        try {
            var service = new ConfiguredReverseGeocodingService("http://127.0.0.1:"+server.getAddress().getPort()+"/slow","","POS-Test",100,new ObjectMapper());
            long started = System.nanoTime(); assertThat(service.reverse(1,2)).isEmpty();
            assertThat(java.time.Duration.ofNanos(System.nanoTime()-started).toMillis()).isLessThan(1500);
        } finally { server.stop(0); }
    }
}
