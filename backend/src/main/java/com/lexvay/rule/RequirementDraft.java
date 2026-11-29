package com.lexvay.rule;

import java.math.BigDecimal;
import java.util.List;

/**
 * A requirement before it is stored: model output or a reviewer's replacement list. {@code searchTerms} are already normalised
 * ({@link SearchTerms}). {@code scope} and {@code scopeBasis} are the model's proposal or a person's setting, null when there is
 * none yet; approval refuses a list in which either is missing (LAW-3).
 */
public record RequirementDraft(String ref, String title, String text, RequirementType type, NumericField numericField,
                               String numericOperator, BigDecimal numericValue, List<String> searchTerms,
                               RequirementScope scope, String scopeBasis) {
}
