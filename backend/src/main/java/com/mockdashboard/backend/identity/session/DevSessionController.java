package com.mockdashboard.backend.identity.session;

import com.mockdashboard.backend.identity.AuthenticatedMarketplaceUserService;
import com.mockdashboard.backend.identity.DbAppUser;
import com.mockdashboard.backend.identity.DevUserSummaryResponse;
import com.mockdashboard.backend.identity.IdentityService;
import com.mockdashboard.backend.identity.MarketplaceUserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@RestController
@Profile("postgres & development-auth & !production")
public class DevSessionController {

    private final IdentityService identityService;
    private final AuthenticatedMarketplaceUserService authenticatedUserService;

    public DevSessionController(
        IdentityService identityService,
        AuthenticatedMarketplaceUserService authenticatedUserService
    ) {
        this.identityService = identityService;
        this.authenticatedUserService = authenticatedUserService;
    }

    @GetMapping("/api/v1/dev/users")
    public List<DevUserSummaryResponse> listUsers() {
        return identityService.listSelectableUsers();
    }

    @PostMapping("/api/v1/dev/session")
    public DevSessionResponse createOrSwitchSession(@Valid @RequestBody DevSessionRequest request, HttpServletRequest httpServletRequest) {
        DbAppUser user = identityService.requireUserById(request.userId());
        SessionMeResponse resolvedSession = identityService.buildSession(user.id());

        List<SimpleGrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_" + resolvedSession.role().toUpperCase()));
        resolvedSession.effectivePermissions().forEach(permission ->
            authorities.add(new SimpleGrantedAuthority(permission))
        );

        Authentication authentication = new UsernamePasswordAuthenticationToken(
            MarketplaceUserPrincipal.development(user.id()),
            null,
            authorities
        );

        SecurityContext securityContext = SecurityContextHolder.createEmptyContext();
        securityContext.setAuthentication(authentication);
        SecurityContextHolder.setContext(securityContext);

        if (httpServletRequest.getSession(false) != null) {
            httpServletRequest.changeSessionId();
        }
        HttpSession session = httpServletRequest.getSession(true);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, securityContext);

        return new DevSessionResponse(
            true,
            user.id(),
            user.organizationId(),
            user.displayName(),
            user.status(),
            resolvedSession.role(),
            resolvedSession.effectiveRoles(),
            resolvedSession.effectivePermissions(),
            resolvedSession.managedCustomerIds(),
            Instant.ofEpochMilli(session.getCreationTime()).toString()
        );
    }

    @GetMapping("/api/v1/me/context")
    public MeContextResponse getMeContext() {
        return identityService.buildUserContext(
            authenticatedUserService.requireCurrentUser(SecurityContextHolder.getContext().getAuthentication()).userId()
        );
    }
}
