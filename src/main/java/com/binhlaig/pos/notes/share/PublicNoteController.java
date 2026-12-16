package com.binhlaig.pos.notes.share;

import com.binhlaig.pos.notes.share.dto.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.*;
import java.util.*;

@RestController @RequestMapping("/api/public/notes")
public class PublicNoteController {
    private final NoteShareService shares;
    private final PublicNoteService submissions;
    public PublicNoteController(NoteShareService shares,PublicNoteService submissions) {this.shares=shares;this.submissions=submissions;}
    @PostMapping("/info")
    public PublicNoteShareInfo info(@RequestHeader(value="X-Note-Share-Token",required=false) String token) {return shares.info(token);}
    @PostMapping(value="/submit",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PublicNoteSubmissionResponse> submit(
            @RequestHeader(value="X-Note-Share-Token",required=false) String token,
            @RequestParam(required=false) String requestId,@RequestParam(required=false) String title,
            @RequestParam(required=false) String content,@RequestParam(required=false) String submittedBy,
            @RequestParam(value="images",required=false) List<MultipartFile> images,MultipartHttpServletRequest request) {
        request.getParameterMap().forEach((field,values)->{
            if(!Set.of("requestId","title","content","submittedBy").contains(field) || values.length!=1)
                throw NoteShareException.bad("INVALID_NOTE_CONTENT","Unexpected or repeated submission field.");
        });
        if(request.getMultiFileMap().keySet().stream().anyMatch(field->!field.equals("images")))
            throw NoteShareException.bad("INVALID_IMAGE","Upload images using the images field.");
        return ResponseEntity.status(HttpStatus.CREATED).body(submissions.submit(token,requestId,title,content,submittedBy,images));
    }
}
