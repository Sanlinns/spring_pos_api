package com.binhlaig.pos.auth.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Optional Nominatim-compatible endpoint. Empty URL disables external coordinate disclosure. */
@Service
public class ConfiguredReverseGeocodingService implements ReverseGeocodingService {
    private final String url;
    private final String key;
    private final String userAgent;
    private final int timeoutMs;
    private final ObjectMapper mapper;
    private final HttpClient client;
    public ConfiguredReverseGeocodingService(
            @Value("${app.location.reverse-geocoding-url:}") String url,
            @Value("${app.location.reverse-geocoding-api-key:}") String key,
            @Value("${app.location.reverse-geocoding-user-agent:POS-DeviceLocation/1.0}") String userAgent,
            @Value("${app.location.reverse-geocoding-timeout-ms:1200}") int timeoutMs, ObjectMapper mapper) {
        this.url = url.trim(); this.key = key; this.userAgent = userAgent;
        this.timeoutMs = Math.max(100, Math.min(2000, timeoutMs)); this.mapper = mapper;
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(this.timeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }
    @Override public Optional<Address> reverse(double latitude, double longitude) {
        if (url.isBlank()) return Optional.empty();
        java.util.concurrent.CompletableFuture<HttpResponse<String>> pending = null;
        try {
            URI uri = UriComponentsBuilder.fromUriString(url).queryParam("lat", latitude).queryParam("lon", longitude)
                    .queryParam("format", "jsonv2").queryParam("zoom", 14).queryParam("addressdetails", 1)
                    .queryParam("accept-language", "en").build().toUri();
            if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) return Optional.empty();
            var request = HttpRequest.newBuilder(uri).timeout(Duration.ofMillis(timeoutMs))
                    .header("Accept", "application/json").header("User-Agent", userAgent);
            if (!key.isBlank()) request.header("Authorization", "Bearer " + key);
            pending = client.sendAsync(request.GET().build(), HttpResponse.BodyHandlers.ofString());
            var response = pending.get(timeoutMs, TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200 || response.body().length() > 65536) return Optional.empty();
            JsonNode address = mapper.readTree(response.body()).path("address");
            if (!address.isObject()) return Optional.empty();
            return Optional.of(new Address(first(address,"country"), first(address,"state","region","province"),
                    first(address,"city","town","village","municipality"), first(address,"city_district","suburb","borough","district","neighbourhood")));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt(); return Optional.empty();
        } catch (Exception ex) {
            // Provider errors, URLs, keys and coordinates are deliberately not logged.
            return Optional.empty();
        } finally { if (pending != null && !pending.isDone()) pending.cancel(true); }
    }
    private static String first(JsonNode node, String... keys) {
        for (String key : keys) { String value = node.path(key).asText(""); if (!value.isBlank()) return value; }
        return null;
    }
}
