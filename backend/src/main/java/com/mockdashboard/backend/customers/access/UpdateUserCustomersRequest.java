package com.mockdashboard.backend.customers.access;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

public record UpdateUserCustomersRequest(
    @NotNull List<@NotBlank String> customerIds
) {
}
