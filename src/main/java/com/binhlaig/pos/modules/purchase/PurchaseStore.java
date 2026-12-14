package com.binhlaig.pos.modules.purchase;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.*;

/** Uses the same datasource/JPA transaction as the existing factory ledgers. */
@Repository @RequiredArgsConstructor
public class PurchaseStore {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    public List<JsonNode> rows(String sql, Object... args) {
        return db.queryForList(sql, args).stream().<JsonNode>map(this::node).toList();
    }
    public ObjectNode node(Map<String,Object> row) {
        ObjectNode node = mapper.createObjectNode();
        row.forEach((key,value) -> {
            StringBuilder name = new StringBuilder(); boolean upper = false;
            for(char c : key.toCharArray()) { if(c=='_') upper=true; else { name.append(upper ? Character.toUpperCase(c) : c); upper=false; } }
            Object safe = value;
            if(value instanceof java.sql.Timestamp t) safe=t.toInstant().toString();
            else if(value instanceof java.sql.Date d) safe=d.toLocalDate().toString();
            else if(value instanceof java.time.temporal.TemporalAccessor || value instanceof java.util.UUID) safe=value.toString();
            node.set(name.toString(), mapper.valueToTree(safe));
        });
        return node;
    }
    public JsonNode purchase(long shop, long id, boolean lock) {
        var rows=rows("select * from purchases where shop_id=? and id=?"+(lock ? " for update" : ""),shop,id);
        if(rows.isEmpty()) throw new PurchaseException(org.springframework.http.HttpStatus.NOT_FOUND,"PURCHASE_NOT_FOUND","Purchase not found in this shop");
        return rows.getFirst();
    }
    public JsonNode detail(long shop,long id) {
        ObjectNode p=(ObjectNode)purchase(shop,id,false);
        p.set("items",mapper.valueToTree(rows("select * from purchase_items where shop_id=? and purchase_id=? order by line_number",shop,id)));
        p.set("payments",mapper.valueToTree(rows("select * from purchase_payments where shop_id=? and purchase_id=? order by id",shop,id)));
        var returns=rows("select * from purchase_returns where shop_id=? and purchase_id=? order by id",shop,id);
        for(JsonNode returned:returns) ((ObjectNode)returned).set("items",mapper.valueToTree(rows(
                "select * from purchase_return_items where shop_id=? and return_id=? order by id",shop,returned.path("id").asLong())));
        p.set("returns",mapper.valueToTree(returns));
        p.set("refunds",mapper.valueToTree(rows("select * from purchase_refunds where shop_id=? and purchase_id=? order by id",shop,id)));
        return p;
    }
}
