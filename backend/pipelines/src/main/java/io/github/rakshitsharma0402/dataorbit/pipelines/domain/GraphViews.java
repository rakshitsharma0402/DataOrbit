package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineGraphView;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Node;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Builds the read-only graph of a valid definition from its canonical form. */
public final class GraphViews {

    private GraphViews() {
    }

    public static PipelineGraphView of(PipelineDefinition definition) {
        List<PipelineGraphView.Input> inputs = new ArrayList<>();
        definition.inputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e ->
                inputs.add(new PipelineGraphView.Input(e.getKey(), e.getValue().asset(), e.getValue().version())));
        List<PipelineGraphView.Output> outputs = new ArrayList<>();
        definition.outputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e ->
                outputs.add(new PipelineGraphView.Output(e.getKey(), e.getValue().asset(), e.getValue().format())));
        List<PipelineGraphView.Node> nodes = new ArrayList<>();
        for (Node node : definition.nodes()) {
            nodes.add(new PipelineGraphView.Node(node.id(), node.type().name().toLowerCase(), summary(node),
                    node.output()));
        }
        List<PipelineGraphView.Edge> edges = PipelineGraph.edges(definition).stream()
                .map(e -> new PipelineGraphView.Edge(e.from(), e.to(), e.data())).toList();
        List<String> plan = PipelineGraph.order(definition).orElse(List.of());
        return new PipelineGraphView(inputs, outputs, nodes, edges, plan);
    }

    /** A short, safe description of what a node does; never its SQL text. */
    static String summary(Node node) {
        return switch (node.type()) {
            case SQL -> "SQL over " + String.join(", ", node.inputs());
            case TRANSFORM -> node.operation().propertyNames().iterator().next();
            case QUALITY -> node.rules().size() + (node.rules().size() == 1 ? " rule" : " rules")
                    + (node.blocking() ? ", blocking" : ", not blocking");
            case WRITE -> "write " + node.output();
        };
    }
}
