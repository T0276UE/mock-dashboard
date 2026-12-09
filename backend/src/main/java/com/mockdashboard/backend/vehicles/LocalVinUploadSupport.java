package com.mockdashboard.backend.vehicles;

import com.mockdashboard.backend.customers.catalog.CustomerCatalog;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;

public final class LocalVinUploadSupport {

    private LocalVinUploadSupport() {
    }

    public static UploadLocalVinAccessRequest forAuthenticatedUser(
        UploadLocalVinAccessRequest request,
        Authentication authentication
    ) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getName() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No authenticated upload session.");
        }

        return normalizedRequest(request, authentication.getName());
    }

    public static UploadLocalVinAccessRequest forAuthenticatedUser(
        UploadLocalVinAccessRequest request,
        UUID uploaderUserId
    ) {
        if (uploaderUserId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "No authenticated upload session.");
        }
        return normalizedRequest(request, uploaderUserId.toString());
    }

    private static UploadLocalVinAccessRequest normalizedRequest(
        UploadLocalVinAccessRequest request,
        String uploaderUserId
    ) {
        List<LocalVinAccessRecord> records = request.records().stream()
            .map(record -> normalize(record, uploaderUserId))
            .toList();
        Set<String> vehicleIds = new HashSet<>();
        if (records.stream().anyMatch(record -> !vehicleIds.add(record.vehicleId()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duplicate vehicleId values are not allowed.");
        }
        return new UploadLocalVinAccessRequest(records);
    }

    private static LocalVinAccessRecord normalize(LocalVinAccessRecord record, String uploaderUserId) {
        String customerId = record.customerId().trim().toUpperCase(Locale.ROOT);
        if (!CustomerCatalog.containsCustomerId(customerId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown customerId: " + customerId);
        }

        return new LocalVinAccessRecord(
            record.vehicleId().trim(),
            customerId,
            record.pendingCustomerId(),
            record.testvehicle(),
            record.vin().trim().toUpperCase(Locale.ROOT),
            trimToNull(record.name()),
            trimToNull(record.make()),
            trimToNull(record.model()),
            trimToNull(record.year()),
            trimToNull(record.timestamp()),
            uploaderUserId
        );
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }
}
