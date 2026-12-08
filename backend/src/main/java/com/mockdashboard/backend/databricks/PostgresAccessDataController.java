package com.mockdashboard.backend.databricks;

import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Profile("postgres & development-auth & !production")
@RequestMapping("/api/v1/local-vin-access")
public class PostgresAccessDataController {

    private final PostgresLocalVinAccessService localVinAccessService;

    public PostgresAccessDataController(PostgresLocalVinAccessService localVinAccessService) {
        this.localVinAccessService = localVinAccessService;
    }

    @GetMapping
    public List<LocalVinAccessRecord> getLocalVinAccess(
        @RequestParam(required = false) String vin,
        @RequestParam(required = false) String customerId,
        @RequestParam(required = false) Integer limit,
        Authentication authentication
    ) {
        int normalizedLimit = limit == null ? 100 : Math.min(Math.max(limit, 1), 1000);
        return localVinAccessService.findLocalVinAccess(vin, customerId, normalizedLimit, authentication);
    }

    @PostMapping
    public UploadLocalVinAccessResponse uploadLocalVinAccess(
        @Valid @RequestBody UploadLocalVinAccessRequest request,
        Authentication authentication
    ) {
        return localVinAccessService.uploadLocalVinAccess(request, authentication);
    }
}
