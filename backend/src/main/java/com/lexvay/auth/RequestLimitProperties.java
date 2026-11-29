package com.lexvay.auth;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * {@code lexvay.request.max-body-size}: the largest body a request that is not a file upload may have (SEC-4). Uploads
 * are bounded by {@code spring.servlet.multipart}; every other body is a JSON document or a registry file, and nothing
 * in the product sends more than a few hundred kilobytes.
 */
@Validated
@ConfigurationProperties("lexvay.request")
public record RequestLimitProperties(@DefaultValue("2MB") @NotNull DataSize maxBodySize) {
}
