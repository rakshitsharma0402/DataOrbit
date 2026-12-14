package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One node of a run.
 *
 * @param nodeId          the node's ID
 * @param nodeType        {@code sql}, {@code transform}, {@code quality} or {@code write}
 * @param position        the node's place in the run's order, from 1
 * @param state           see {@link StepState}
 * @param attempts        node attempts made (node retries of specification 06)
 * @param rowCount        rows the node produced or checked, once known
 * @param outputAlias     for a write node: the output alias
 * @param outputAssetId   for a write node: the asset the version belongs to
 * @param outputVersionId for a write node: the version it wrote, registered only when the run succeeds
 * @param qualityOutcome  for a quality node: {@code PASSED}, {@code FAILED} or {@code ERROR}
 * @param qualityRules    for a quality node: one result per rule
 * @param failureCode     a stable code when the step failed
 * @param safeDiagnostic  a message without data values or paths when the step failed
 */
public record RunStepView(String nodeId, String nodeType, int position, StepState state, int attempts,
        Instant startedAt, Instant finishedAt, Long rowCount, String outputAlias, UUID outputAssetId,
        UUID outputVersionId, String qualityOutcome, List<QualityRuleOutcome> qualityRules, String failureCode,
        String safeDiagnostic) {

    public RunStepView {
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(nodeType, "nodeType");
        Objects.requireNonNull(state, "state");
        qualityRules = qualityRules == null ? List.of() : List.copyOf(qualityRules);
    }
}
