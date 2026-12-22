package com.binhlaig.pos.face;

import com.binhlaig.pos.auth.dto.AuthResponse;
import com.binhlaig.pos.auth.session.*;
import com.binhlaig.pos.face.service.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/staff/face")
public class FaceController {
    private final FaceWorkflow workflow;
    private final FaceSessionService sessions;
    private final SessionCookies cookies;
    private final ClientMetadataResolver metadata;
    public FaceController(FaceWorkflow workflow,FaceSessionService sessions,SessionCookies cookies,ClientMetadataResolver metadata) {
        this.workflow=workflow;this.sessions=sessions;this.cookies=cookies;this.metadata=metadata;
    }
    public record ChallengeRequest(@Positive long staffId,@NotNull String purpose,boolean consent) {}
    public record SettingsRequest(@NotNull Boolean enabled,@PositiveOrZero Long version) {}
    public record RedeemRequest(@Positive long staffId,@NotBlank @Size(max=43) String verificationResult) {
        @Override public String toString(){return "FaceRedeemRequest[redacted]";}
    }

    @GetMapping("/status")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public FaceWorkflow.Status status(Authentication authentication){return workflow.status(authentication,null);}

    @GetMapping("/diagnostics")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public FaceWorkflow.DiagnosticStatus diagnostics(Authentication authentication){return workflow.diagnostics(authentication);}
    @GetMapping("/settings")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public FaceWorkflow.Status settings(Authentication authentication){return workflow.settings(authentication);}
    @PutMapping("/settings")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public FaceWorkflow.Status updateSettings(Authentication authentication,@Valid @RequestBody SettingsRequest request) {
        return workflow.updateSettings(authentication,request.enabled(),request.version());
    }
    @GetMapping("/{staffId:[0-9]+}")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public FaceWorkflow.Status staffStatus(Authentication authentication,@PathVariable long staffId){return workflow.status(authentication,staffId);}
    @PostMapping("/challenge")
    public FaceWorkflow.Challenge challenge(Authentication authentication,@Valid @RequestBody ChallengeRequest request) {
        return workflow.challenge(authentication,request.staffId(),request.purpose(),request.consent());
    }
    @PostMapping(value="/register",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    public FaceWorkflow.Status register(Authentication authentication,@RequestParam long staffId,@RequestParam String challenge,
                                        @RequestParam boolean consent,@RequestPart("image") MultipartFile image,
                                        @RequestParam(required=false) @Size(max=16384) String padEvidence) {
        return workflow.register(authentication,staffId,challenge,consent,image,padEvidence);
    }
    @PostMapping(value="/verify",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public FaceWorkflow.Result verify(Authentication authentication,@RequestParam long staffId,@RequestParam String challenge,
                                      @RequestPart("image") MultipartFile image,
                                      @RequestParam(required=false) @Size(max=16384) String padEvidence) {return workflow.verify(authentication,staffId,challenge,image,padEvidence);}
    @PostMapping("/redeem")
    public AuthResponse redeem(Authentication authentication,@Valid @RequestBody RedeemRequest body,
                               @RequestHeader("X-Device-ID") String deviceId,@RequestHeader("X-Device-Name") String deviceName,
                               HttpServletRequest request,HttpServletResponse response) {
        cookies.requireOrigin(request);
        var result=sessions.redeem(authentication,body.staffId(),body.verificationResult(),deviceId,deviceName,metadata.resolve(request));
        cookies.write(response,result.refreshToken(),result.sessionExpiresAt());
        return result.response();
    }
    @DeleteMapping("/{staffId:[0-9]+}")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication,@PathVariable long staffId){workflow.delete(authentication,staffId);}
    @PostMapping("/{staffId:[0-9]+}/rotate-key")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rotate(Authentication authentication,@PathVariable long staffId){workflow.rotate(authentication,staffId);}
}
