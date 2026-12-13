package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.quality.domain.RecordEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.domain.RuleValidation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * The checks a list of rules must pass before it can be evaluated, the same for an asset's rule set
 * and for the rules of a pipeline quality node (specification 06): limits, bounds, patterns and
 * allowed values. Pure; field names are JSON Pointers below {@code /rules/<index>}.
 */
public final class QualityRuleChecks {

    private QualityRuleChecks() {
    }

    /** The problems of the rules, empty when they can be evaluated. */
    public static List<FieldError> problems(List<RuleDefinition> rules) {
        return RuleValidation.problems(rules);
    }

    /** Thrown by {@link #evaluate} when {@code stop} asked it to stop between records. */
    public static final class Stopped extends IOException {
        public Stopped() {
            super("the evaluation was stopped");
        }
    }

    /**
     * Evaluates rules that belong to no asset, such as those of a pipeline quality node, in one pass
     * over the records (closing the reader). Nothing is stored: the caller keeps the results. Rule
     * IDs are derived from {@code scope} and the rule's position, so the same node gives the same IDs.
     *
     * @param scope a UUID that names the rules' owner, for example the node of a pipeline version
     * @param stop  checked between records; when it answers true the evaluation stops with {@link Stopped}
     * @throws IllegalArgumentException if the rules have problems (see {@link #problems})
     */
    public static QualityEvaluation evaluate(UUID scope, List<RuleDefinition> rules, RecordReader reader,
            BooleanSupplier stop) throws IOException {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(stop, "stop");
        if (!problems(rules).isEmpty()) {
            throw new IllegalArgumentException("the rules have problems");
        }
        List<RuleView> views = new ArrayList<>();
        for (int i = 0; i < rules.size(); i++) {
            views.add(new RuleView(derived(scope, "rule:" + i), i + 1, rules.get(i)));
        }
        RuleSetView ruleSet = rules.isEmpty() ? null
                : new RuleSetView(derived(scope, "rules"), new AssetId(scope), 1, views, Instant.EPOCH);
        try (RecordReader records = reader) {
            RecordEvaluation evaluation = new RecordEvaluation(ruleSet);
            Optional<DataRecord> next;
            long seen = 0;
            while ((next = records.next()).isPresent()) {
                if ((++seen & 1023) == 0 && stop.getAsBoolean()) {
                    throw new Stopped();
                }
                evaluation.accept(next.get());
            }
            return evaluation.finish();
        }
    }

    private static UUID derived(UUID scope, String part) {
        return UUID.nameUUIDFromBytes(("dataorbit-quality:" + scope + ":" + part).getBytes(StandardCharsets.UTF_8));
    }
}
