package com.lexvay.llm;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Read side of the stored model calls: totals only, never the stored input or output. */
@Repository
public class LlmUsageRepository {

    public record PurposeUsage(LlmPurpose purpose, long calls, long inputTokens, long outputTokens, long durationMs) {
    }

    /** The tokens one model used in a period, summed over calls. */
    public record ModelUsage(String model, long inputTokens, long outputTokens) {
    }

    private final JdbcClient jdbc;

    public LlmUsageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One aggregate over the assessment's calls, grouped by purpose. Calls without token counts add zero. */
    public List<PurposeUsage> forAssessment(UUID assessmentId) {
        return jdbc.sql("""
                SELECT purpose, count(*) AS calls,
                       coalesce(sum(input_tokens), 0) AS input_tokens,
                       coalesce(sum(output_tokens), 0) AS output_tokens,
                       coalesce(sum(duration_ms), 0) AS duration_ms
                FROM llm_call WHERE assessment_id = :assessmentId
                GROUP BY purpose ORDER BY purpose
                """)
                .param("assessmentId", assessmentId)
                .query((rs, i) -> new PurposeUsage(LlmPurpose.valueOf(rs.getString("purpose")), rs.getLong("calls"),
                        rs.getLong("input_tokens"), rs.getLong("output_tokens"), rs.getLong("duration_ms")))
                .list();
    }

    /**
     * What every tenant has used since the start of the current UTC month, by model, counting only calls that cost
     * money: those stored with {@code metered: true} in their request ({@link LlmCallRecorder}), and those stored
     * without the key, which predate it and so count (fail closed). Calls stored with {@code metered: false}, a model the
     * operator runs, and the scripted model's calls (free, named by {@code scriptedModel}) are left out. The budget
     * belongs to the deployment's one provider account, so this crosses tenants, through {@code spend_gate_metered_usage}
     * (SEC-5, D-795): a SECURITY DEFINER function that returns totals by model and never the stored input or output. It
     * runs in its own transaction so a caller's transaction never waits on it.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public List<ModelUsage> meteredThisMonth(String scriptedModel) {
        return jdbc.sql("SELECT model, input_tokens, output_tokens FROM spend_gate_metered_usage(:scriptedModel)")
                .param("scriptedModel", scriptedModel)
                .query((rs, i) -> new ModelUsage(rs.getString("model"), rs.getLong("input_tokens"), rs.getLong("output_tokens")))
                .list();
    }
}
