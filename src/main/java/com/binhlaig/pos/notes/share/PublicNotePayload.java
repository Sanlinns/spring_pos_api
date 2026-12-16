package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.notes.NoteImageReferences;
import org.springframework.web.multipart.MultipartFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Validates untrusted Markdown without rendering it; images can only come from submitted files. */
final class PublicNotePayload {
    final UUID requestId;
    final String title,content,submittedBy;
    final List<MultipartFile> images;
    PublicNotePayload(String requestId,String title,String content,String submittedBy,List<MultipartFile> images) {
        try {
            this.requestId=UUID.fromString(requestId);
            if(!this.requestId.toString().equalsIgnoreCase(requestId)) throw new IllegalArgumentException();
        } catch(RuntimeException ex) {throw NoteShareException.bad("INVALID_REQUEST_ID","A UUID requestId is required.");}
        if(title==null || title.strip().isBlank() || invalid(title) || length(title.strip())>160)
            throw NoteShareException.bad("INVALID_NOTE_TITLE","A nonblank title of at most 160 characters is required.");
        this.title=title.strip();this.content=content==null?"":content;
        this.images=images==null?List.of():List.copyOf(images);
        String by=submittedBy==null?null:submittedBy.strip();
        if(by!=null && (invalid(by) || length(by)>100)) throw badContent();
        this.submittedBy=by==null || by.isBlank()?null:by;
        if(invalid(this.content) || length(this.content)>100000 || (this.content.isBlank() && this.images.isEmpty())) throw badContent();
        String normalized=NoteImageReferences.normalized(this.content).replace("\\", "");
        // All visitor-supplied image syntax and raw HTML are forbidden, including encoded variants.
        // Ordinary Markdown (headings, lists, code, emphasis, text links) is stored without rendering.
        if(normalized.contains("![") || normalized.contains("<") || normalized.contains("/api/notes/")
                || normalized.contains("data:") || normalized.contains("javascript:") || normalized.contains("vbscript:") || normalized.contains("file:")) throw badContent();
    }
    private static boolean invalid(String value) {return value.indexOf(0)>=0;}
    private static int length(String value) {return value.codePointCount(0,value.length());}
    private static NoteShareException badContent() {return NoteShareException.bad("INVALID_NOTE_CONTENT","Provide valid Markdown text or uploaded images; inline images, HTML and private attachment references are not allowed.");}

    String fingerprint() {
        MessageDigest digest=NoteShareTokens.digest();
        try (var out=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),digest))) {
            field(out,title);field(out,content);field(out,submittedBy);out.writeInt(images.size());
            long total=0;
            for(MultipartFile file:images) {
                if(file==null || file.isEmpty()) throw NoteShareException.bad("INVALID_IMAGE","An uploaded image is empty.");
                if(file.getSize()>10485760) throw tooLarge();
                field(out,file.getOriginalFilename());field(out,file.getContentType()==null?null:file.getContentType().toLowerCase(Locale.ROOT));
                MessageDigest imageDigest=NoteShareTokens.digest();long size=0;
                try(InputStream input=file.getInputStream()) {
                    byte[] buffer=new byte[8192];int read;
                    while((read=input.read(buffer))!=-1) {
                        size+=read;total+=read;
                        if(size>10485760 || total>104857600) throw tooLarge();
                        imageDigest.update(buffer,0,read);
                    }
                }
                out.writeLong(size);out.write(imageDigest.digest());
            }
        } catch(IOException ex) {throw NoteShareException.bad("INVALID_IMAGE","Unable to read an uploaded image.");}
        return HexFormat.of().formatHex(digest.digest());
    }
    private void field(DataOutputStream out,String text) throws IOException {
        if(text==null) {out.writeInt(-1);return;}
        byte[] bytes=text.getBytes(StandardCharsets.UTF_8);out.writeInt(bytes.length);out.write(bytes);
    }
    static NoteShareException tooLarge() {return new NoteShareException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,"IMAGE_TOO_LARGE","Image or request exceeds the size limit.");}
}
