package com.binhlaig.pos.notes;
import com.binhlaig.pos.auth.AccountPrincipal;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Table(name="shop_account_notes")
public class Note {
 @Id UUID id;
 @Column(nullable=false,updatable=false) Long shopId;
 @Enumerated(EnumType.STRING) @Column(nullable=false,length=20,updatable=false) AccountPrincipal.AccountType accountType;
 @Column(nullable=false,updatable=false) Long accountId;
 @Column(nullable=false,length=160) String title;
 @Column(nullable=false,columnDefinition="text") String content;
 @Version @Column(nullable=false) long revision;
 @Column(nullable=false,updatable=false) Instant createdAt;
 @Column(nullable=false) Instant updatedAt;
 @Column(length=30,updatable=false) String source="PRIVATE";
 @Column(updatable=false) UUID shareLinkId;
 @Column(length=100,updatable=false) String submittedBy;
 @Column(updatable=false) Instant submittedAt;
 protected Note() {}
 Note(AccountPrincipal p,String title,String content) {
  this(p.shopId(),p.accountType(),p.accountId(),title,content);
 }
 Note(Long shopId,AccountPrincipal.AccountType type,Long accountId,String title,String content) {
  id=UUID.randomUUID();this.shopId=shopId;accountType=type;this.accountId=accountId;
  this.title=title;this.content=content;createdAt=Instant.now();updatedAt=createdAt;
 }
}
