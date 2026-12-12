package com.binhlaig.pos.modules.product;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;

@Service @RequiredArgsConstructor
public class StockRequestService {
    private final EntityManager entityManager;
    private final StockRequestRepository repository;
    private final ObjectMapper mapper;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockShop(Long shopId) {
        entityManager.createNativeQuery("select 1 from pg_advisory_xact_lock(:shop)")
                .setParameter("shop", shopId).getSingleResult();
    }

    /** Called after execute() acquires the shop/request locks; cart order never determines row lock order. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockProducts(Long shopId, java.util.Collection<Long> productIds) {
        if (productIds == null || productIds.isEmpty() || productIds.stream().anyMatch(id -> id == null || id <= 0))
            throw new IllegalArgumentException("Positive product IDs required");
        var ids = productIds.stream().distinct().sorted().toList();
        var locked = entityManager.createNativeQuery("select id from products where shop_id=:shop and id in (:ids) order by id for update")
                .setParameter("shop", shopId).setParameter("ids", ids).getResultList();
        if (locked.size() != ids.size()) throw new IllegalArgumentException("Product not found in this shop.");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T execute(Long shopId, String requestId, String channel, Object payload,
                         Class<T> responseType, Supplier<T> action) {
        if (shopId == null || requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,100}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "requestId is required (1-100 letters, digits, underscore or hyphen)");
        }
        // Global per-shop order: shop advisory lock, request lock, product/balance rows.
        // Shared with Receiving; serializes arbitrary cart order across API instances.
        lockShop(shopId);
        // Serializes retries even before a row exists; released on commit/rollback.
        entityManager.createNativeQuery("select 1 from pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .setParameter("key", "stock-request:" + shopId + ":" + requestId).getSingleResult();
        try {
            String json = mapper.writeValueAsString(payload);
            String legacyFingerprint = fingerprint(json);
            // POS money and quantity spelling (7500 vs 7500.00) must not change payment identity.
            // Keep accepting the original raw fingerprint for requests completed before this change.
            String fingerprint = ("POS".equals(channel) || channel.startsWith("PURCHASE_")) ? fingerprint(normalize(mapper.reader()
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .readTree(json)).toString()) : legacyFingerprint;
            var existing = repository.findByShopIdAndRequestKey(shopId, requestId);
            if (existing.isPresent()) {
                StockRequest old = existing.get();
                if (!old.getChannel().equals(channel) || (!old.getFingerprint().equals(fingerprint)
                        && !old.getFingerprint().equals(legacyFingerprint))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "requestId already used for a different operation or payload");
                }
                if (channel.startsWith("PURCHASE_")) return mapper.readerFor(responseType)
                        .with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .readValue(old.getResponseJson());
                return mapper.readValue(old.getResponseJson(), responseType);
            }
            T result = action.get();
            if (channel.startsWith("PURCHASE_")) result = mapper.readerFor(responseType)
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .readValue(mapper.writeValueAsString(result));
            StockRequest record = new StockRequest();
            record.setShopId(shopId);
            record.setRequestKey(requestId);
            record.setChannel(channel);
            record.setFingerprint(fingerprint);
            record.setResponseJson(mapper.writeValueAsString(result));
            repository.save(record);
            return result;
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Unable to encode stock request", e);
        }
    }

    private static String fingerprint(String json) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
    }

    private static com.fasterxml.jackson.databind.JsonNode normalize(com.fasterxml.jackson.databind.JsonNode node) {
        if (node.isNumber()) return com.fasterxml.jackson.databind.node.DecimalNode.valueOf(node.decimalValue().stripTrailingZeros());
        if (node.isArray()) {
            var array = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            node.forEach(value -> array.add(normalize(value)));
            return array;
        }
        if (node.isObject()) {
            var object = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
            var names = new java.util.TreeSet<String>(); node.fieldNames().forEachRemaining(names::add);
            names.forEach(name -> object.set(name, normalize(node.get(name))));
            return object;
        }
        return node;
    }
}
