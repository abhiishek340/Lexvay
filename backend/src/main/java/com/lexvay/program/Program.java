package com.lexvay.program;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * {@code withdrawn} is set when an academic export withdrew the program: it can no longer be assessed (AC-2b).
 * {@code origin} is set when an export created it (AC-2c).
 */
public record Program(UUID id, String name, String licenseType, String catalogYear, List<String> jurisdictions,
                      OffsetDateTime createdAt, UUID createdBy, Withdrawal withdrawn, Origin origin) {
}
