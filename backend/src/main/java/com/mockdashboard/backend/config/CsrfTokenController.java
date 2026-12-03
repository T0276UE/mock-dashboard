package com.mockdashboard.backend.config;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CsrfTokenController {

    @GetMapping("/api/v1/security/csrf")
    public CsrfTokenResponse getToken(
        @RequestAttribute("_csrf") CsrfToken csrfToken,
        HttpServletResponse response
    ) {
        response.setHeader("Cache-Control", "no-store");
        return new CsrfTokenResponse(csrfToken.getHeaderName(), csrfToken.getToken());
    }

    public record CsrfTokenResponse(String headerName, String token) {
    }
}
