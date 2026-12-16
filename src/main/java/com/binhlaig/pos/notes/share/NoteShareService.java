package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.notes.share.dto.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service @Transactional
public class NoteShareService {
    private final NoteShareLinkRepository links;
    private final NoteShareOwnerPolicy policy;
    public NoteShareService(NoteShareLinkRepository links,NoteShareOwnerPolicy policy) {this.links=links;this.policy=policy;}

    public NoteShareResponse create(Authentication authentication,CreateNoteShareRequest request) {
        var owner=policy.owner(authentication);
        JsonNode body=request==null?null:request.fields();
        if(body==null || !body.isObject()) throw settings();
        body.fieldNames().forEachRemaining(f->{if(!Set.of("linkName","allowImages","maxImages","maxSubmissions","expiresInDays").contains(f)) throw settings();});
        JsonNode name=body.get("linkName");
        if(name==null || !name.isTextual()) throw settings();
        String text=name.textValue().strip();
        if(text.isBlank() || text.indexOf(0)>=0 || text.codePointCount(0,text.length())>160) throw settings();
        boolean allow=true;
        if(body.has("allowImages")) {if(!body.get("allowImages").isBoolean()) throw settings();allow=body.get("allowImages").booleanValue();}
        int images=integer(body,"maxImages",5,1,10),max=integer(body,"maxSubmissions",100,1,10000),days=integer(body,"expiresInDays",7,1,90);
        String token=NoteShareTokens.generate(); Instant now=Instant.now();
        NoteShareLink link=new NoteShareLink();
        link.id=UUID.randomUUID();link.shopId=owner.shopId();link.accountType=owner.accountType();link.accountId=owner.accountId();
        link.linkName=text;link.tokenHash=NoteShareTokens.tokenHash(token);link.active=true;link.allowImages=allow;
        link.maxImages=images;link.maxSubmissions=max;link.createdAt=now;link.updatedAt=now;link.expiresAt=now.plus(days,ChronoUnit.DAYS);
        return response(links.saveAndFlush(link),token);
    }

    @Transactional(readOnly=true)
    public List<NoteShareResponse> list(Authentication authentication) {
        var owner=policy.owner(authentication);
        return links.findAllByShopIdAndAccountTypeAndAccountIdOrderByCreatedAtDescIdDesc(owner.shopId(),owner.accountType(),owner.accountId())
                .stream().map(link->response(link,null)).toList();
    }
    public void revoke(Authentication authentication,UUID id) {
        var link=owned(authentication,id);link.active=false;
        if(link.revokedAt==null) link.revokedAt=Instant.now();
        link.updatedAt=Instant.now();links.flush();
    }
    public NoteShareResponse rotate(Authentication authentication,UUID id) {
        var link=owned(authentication,id);usable(link);
        String token=NoteShareTokens.generate();link.tokenHash=NoteShareTokens.tokenHash(token);link.updatedAt=Instant.now();links.flush();
        return response(link,token);
    }
    @Transactional(readOnly=true)
    public NoteShareLink resolve(String token) {
        var link=links.findByTokenHash(NoteShareTokens.tokenHash(token)).orElseThrow(NoteShareException::invalid);
        usable(link);return link;
    }
    @Transactional(readOnly=true)
    public PublicNoteShareInfo info(String token) {
        var link=resolve(token);
        if(link.submissionCount>=link.maxSubmissions) throw NoteShareException.limit();
        return new PublicNoteShareInfo(link.linkName,link.allowImages,link.maxImages,link.expiresAt.toEpochMilli());
    }
    void usable(NoteShareLink link) {
        if(!link.active || link.revokedAt!=null) throw new NoteShareException(HttpStatus.GONE,"SHARE_LINK_REVOKED","This share link has been revoked.");
        if(!link.expiresAt.isAfter(Instant.now())) throw new NoteShareException(HttpStatus.GONE,"SHARE_LINK_EXPIRED","This share link has expired.");
        policy.validate(link);
    }
    private NoteShareLink owned(Authentication authentication,UUID id) {
        var owner=policy.owner(authentication);
        return links.lockOwned(id,owner.shopId(),owner.accountType(),owner.accountId()).orElseThrow(NoteShareException::invalid);
    }
    private int integer(JsonNode body,String name,int fallback,int min,int max) {
        if(!body.has(name)) return fallback;
        JsonNode value=body.get(name);
        if(!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue()<min || value.intValue()>max) throw settings();
        return value.intValue();
    }
    private NoteShareException settings() {return NoteShareException.bad("INVALID_SHARE_REQUEST","Invalid share link settings.");}
    private NoteShareResponse response(NoteShareLink link,String token) {
        return new NoteShareResponse(link.id,link.linkName,token,link.active,link.allowImages,link.maxImages,link.maxSubmissions,
                link.submissionCount,link.status(Instant.now()),link.expiresAt.toEpochMilli(),link.createdAt.toEpochMilli(),link.updatedAt.toEpochMilli(),
                link.revokedAt==null?null:link.revokedAt.toEpochMilli());
    }
}
