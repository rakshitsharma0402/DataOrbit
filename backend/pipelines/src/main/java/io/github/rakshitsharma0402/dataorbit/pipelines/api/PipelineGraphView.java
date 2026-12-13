package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import java.util.List;

/**
 * The read-only graph of a valid version, drawn from its stored canonical form (book 3.6): the input
 * and output aliases, the nodes, the edges and the plan order.
 */
public record PipelineGraphView(List<Input> inputs, List<Output> outputs, List<Node> nodes, List<Edge> edges,
        List<String> plan) {

    public PipelineGraphView {
        inputs = List.copyOf(inputs);
        outputs = List.copyOf(outputs);
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
        plan = List.copyOf(plan);
    }

    /** An input alias; {@code version} is {@code null} for the latest version. */
    public record Input(String alias, String asset, Integer version) {
    }

    /** An output alias. */
    public record Output(String alias, String asset, String format) {
    }

    /** A node; {@code output} is set for write nodes only. */
    public record Node(String id, String type, String summary, String output) {
    }

    /** An edge: {@code data} for an input, otherwise an ordering-only {@code dependsOn}. */
    public record Edge(String from, String to, boolean data) {
    }
}
