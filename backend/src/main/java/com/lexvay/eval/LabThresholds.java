package com.lexvay.eval;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Shape of eval/lab-thresholds.yml: one pre-agreed limit per {@link LabMetric}, a rate between 0 and 1 or the word
 * {@code unset}. A limit is agreed before a run, never fitted to it; a metric nobody has measured yet is {@code unset} and
 * neither passes nor fails a run. A limit applies to the pipeline's point estimate, which the report prints beside its interval.
 * {@code limits} apply to the score pooled over the run's keys; {@code keyLimits} hold one key to limits of its own, whatever
 * the pooled ones are (EV-3, D-704): a metric a key does not name is not limited for that key.
 */
public record LabThresholds(Map<String, Limit> limits, Map<String, Map<String, Limit>> keyLimits) {

    public enum Status {
        OK, FAIL, UNSET
    }

    public record Limit(Double value) {

        static final String UNSET = "unset";

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static Limit of(JsonNode node) {
            if (node.isString() && UNSET.equals(node.asString())) {
                return new Limit(null);
            }
            if (node.isNumber() && node.asDouble() >= 0 && node.asDouble() <= 1) {
                return new Limit(node.asDouble());
            }
            throw new IllegalArgumentException("a limit is a rate between 0 and 1, or the word unset: " + node);
        }

        public boolean isSet() {
            return value != null;
        }
    }

    public LabThresholds {
        Set<String> expected = Arrays.stream(LabMetric.values()).map(LabMetric::key).collect(Collectors.toSet());
        if (!limits.keySet().equals(expected)) {
            throw new IllegalArgumentException("lab-thresholds.yml must give exactly one limit for each of " + expected + ", not " + limits.keySet());
        }
        keyLimits = keyLimits == null ? Map.of() : keyLimits;
        keyLimits.forEach((key, own) -> {
            if (!expected.containsAll(own.keySet())) {
                throw new IllegalArgumentException("lab-thresholds.yml keyLimits of " + key + " name a metric that is not one of " + expected + ": " + own.keySet());
            }
        });
    }

    public LabThresholds(Map<String, Limit> limits) {
        this(limits, null);
    }

    public Limit limit(LabMetric metric) {
        return limits.get(metric.key());
    }

    public Status status(LabMetric metric, Ratio ratio) {
        return status(limit(metric), metric, ratio);
    }

    /** The status of a metric against the limit {@code keyId} is held to on its own; unset when the key has none for it. */
    public Status status(String keyId, LabMetric metric, Ratio ratio) {
        return status(keyLimits.getOrDefault(keyId, Map.of()).get(metric.key()), metric, ratio);
    }

    private static Status status(Limit limit, LabMetric metric, Ratio ratio) {
        if (limit == null || !limit.isSet()) {
            return Status.UNSET;
        }
        boolean ok = metric.direction() == LabMetric.Direction.MAXIMUM
                ? Thresholds.withinMaximum(ratio, limit.value()) : Thresholds.meetsMinimum(ratio, limit.value());
        return ok ? Status.OK : Status.FAIL;
    }

    /** Every limit the pooled metrics break, in plain language. Empty means the run passes. */
    public List<String> breaches(Map<LabMetric, Ratio> metrics) {
        return breaches("", limits, metrics);
    }

    /** Every limit that {@code keyId} is held to on its own and its metrics break; empty when the key has no limit of its own. */
    public List<String> breaches(String keyId, Map<LabMetric, Ratio> metrics) {
        return breaches("key " + keyId + ": ", keyLimits.getOrDefault(keyId, Map.of()), metrics);
    }

    private static List<String> breaches(String prefix, Map<String, Limit> limits, Map<LabMetric, Ratio> metrics) {
        List<String> out = new ArrayList<>();
        for (LabMetric metric : LabMetric.values()) {
            Ratio ratio = metrics.get(metric);
            if (status(limits.get(metric.key()), metric, ratio) == Status.FAIL) {
                out.add(prefix + metric.label().toLowerCase(Locale.ROOT) + " "
                        + (ratio.denominator() == 0 ? "cannot be measured: the key has nothing to compare" : ratio.percent() + " (" + ratio.counts() + ") breaks the limit "
                        + metric.direction().symbol() + " " + Thresholds.percent(limits.get(metric.key()).value())));
            }
        }
        return out;
    }

    /** The limit as the report prints it. */
    public String describe(LabMetric metric) {
        return describe(limit(metric), metric);
    }

    /** The limit {@code keyId} is held to on its own, as the report prints it. */
    public String describe(String keyId, LabMetric metric) {
        return describe(keyLimits.getOrDefault(keyId, Map.of()).get(metric.key()), metric);
    }

    private static String describe(Limit limit, LabMetric metric) {
        return limit == null || !limit.isSet() ? "unset" : metric.direction().symbol() + " " + Thresholds.percent(limit.value());
    }
}
