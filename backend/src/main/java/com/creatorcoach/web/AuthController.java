package com.creatorcoach.web;

import com.creatorcoach.config.AppProperties;
import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.service.AuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

@RestController
@RequestMapping("/api/auth/instagram")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final AuthService auth;
    private final AppProperties props;

    public AuthController(AuthService auth, AppProperties props) {
        this.auth = auth;
        this.props = props;
    }

    /** Frontend's "Connect Instagram" button links here. */
    @GetMapping("/login")
    public ResponseEntity<Void> login() {
        AppProperties.Instagram ig = props.instagram();
        if (isBlank(ig.clientId()) || isBlank(ig.clientSecret())) {
            log.warn("Instagram login attempted but IG_CLIENT_ID / IG_CLIENT_SECRET are not set");
            return redirect(frontend("/", "Instagram app is not configured. Set IG_CLIENT_ID and "
                    + "IG_CLIENT_SECRET in backend/.env (see README, section 1), then restart the backend."));
        }
        return redirect(auth.startLogin());
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** Instagram redirects here after the creator approves (or cancels). */
    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(name = "error_description", required = false) String errorDescription) {
        if (code == null) {
            return redirect(frontend("/", errorDescription == null ? "Instagram login was cancelled." : errorDescription));
        }
        try {
            IgAccount acc = auth.completeLogin(code, state);
            return redirect(frontend("/accounts/" + acc.getId(), null));
        } catch (RuntimeException e) {
            log.warn("Instagram login failed: {}", redact(String.valueOf(e.getMessage())));
            return redirect(frontend("/", e.getMessage()));
        }
    }

    private URI frontend(String path, String error) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(props.frontendUrl() + path);
        if (error != null) b.queryParam("error", redact(error));
        return b.build().encode().toUri();
    }

    /** Error text ends up in the browser's address bar, so never let a token or secret ride along. */
    static String redact(String s) {
        String out = s.replaceAll("(access_token|client_secret|input_token|fb_exchange_token|code)=[^&\\s\"]+", "$1=[hidden]")
                .replaceAll("\\bEA[A-Za-z0-9]{40,}", "[token]")
                .replaceAll("\\bIG[A-Za-z0-9]{40,}", "[token]");
        return out.length() > 1200 ? out.substring(0, 1200) + "…" : out;
    }

    private static ResponseEntity<Void> redirect(URI to) {
        HttpHeaders h = new HttpHeaders();
        h.setLocation(to);
        return new ResponseEntity<>(h, HttpStatus.FOUND);
    }
}
