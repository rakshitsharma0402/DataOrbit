package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Node;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The dependency graph of a definition's nodes: an edge from every node named in a node's
 * {@code inputs} or {@code dependsOn} to that node. Input aliases are sources, not nodes. The plan is a
 * topological order (Kahn's algorithm); among nodes that are ready at the same time the one written
 * first in the definition comes first, so the order is stable.
 */
public final class PipelineGraph {

    private PipelineGraph() {
    }

    /** An edge between two nodes, or from an input alias to a node ({@code data} false for dependsOn). */
    public record Edge(String from, String to, boolean data) {
    }

    /** The edges between nodes and from input aliases to nodes, in definition order. */
    public static List<Edge> edges(PipelineDefinition definition) {
        List<Edge> edges = new ArrayList<>();
        for (Node node : definition.nodes()) {
            for (String input : node.inputs()) {
                edges.add(new Edge(input, node.id(), true));
            }
            for (String dependency : node.dependsOn()) {
                edges.add(new Edge(dependency, node.id(), false));
            }
        }
        return edges;
    }

    /**
     * The node IDs in plan order, or empty when the graph has a cycle. References that name neither a
     * node nor an input are ignored here; semantic validation reports them.
     */
    public static Optional<List<String>> order(PipelineDefinition definition) {
        Map<String, Node> nodes = new HashMap<>();
        for (Node node : definition.nodes()) {
            nodes.putIfAbsent(node.id(), node);
        }
        Map<String, Integer> waiting = new HashMap<>();
        Map<String, List<String>> next = new HashMap<>();
        for (Node node : nodes.values()) {
            Set<String> before = new LinkedHashSet<>();
            before.addAll(node.inputs());
            before.addAll(node.dependsOn());
            before.retainAll(nodes.keySet());
            waiting.put(node.id(), before.size());
            for (String b : before) {
                next.computeIfAbsent(b, k -> new ArrayList<>()).add(node.id());
            }
        }
        List<String> order = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        while (order.size() < nodes.size()) {
            String ready = null;
            for (Node node : definition.nodes()) {
                if (!done.contains(node.id()) && waiting.get(node.id()) == 0 && nodes.get(node.id()) == node) {
                    ready = node.id();
                    break;
                }
            }
            if (ready == null) {
                return Optional.empty();
            }
            done.add(ready);
            order.add(ready);
            for (String after : next.getOrDefault(ready, List.of())) {
                waiting.merge(after, -1, Integer::sum);
            }
        }
        return Optional.of(List.copyOf(order));
    }

    /** The IDs of the nodes that are on a cycle or wait for one, in definition order. */
    public static List<String> blocked(PipelineDefinition definition) {
        Optional<List<String>> order = order(definition);
        if (order.isPresent()) {
            return List.of();
        }
        // Remove nodes that can be ordered; what remains is on or behind a cycle.
        Map<String, Node> nodes = new HashMap<>();
        for (Node node : definition.nodes()) {
            nodes.putIfAbsent(node.id(), node);
        }
        Set<String> placed = new LinkedHashSet<>();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Node node : nodes.values()) {
                if (placed.contains(node.id())) {
                    continue;
                }
                Set<String> before = new LinkedHashSet<>(node.inputs());
                before.addAll(node.dependsOn());
                before.retainAll(nodes.keySet());
                if (placed.containsAll(before)) {
                    placed.add(node.id());
                    changed = true;
                }
            }
        }
        List<String> rest = new ArrayList<>();
        for (Node node : definition.nodes()) {
            if (!placed.contains(node.id()) && !rest.contains(node.id())) {
                rest.add(node.id());
            }
        }
        return rest;
    }

    /**
     * The input aliases whose data reaches a node through {@code inputs} edges (not {@code dependsOn}),
     * sorted by alias: the sources of the lineage edges of a write node's output.
     */
    public static List<String> sourceInputs(PipelineDefinition definition, String nodeId) {
        Map<String, Node> nodes = new HashMap<>();
        for (Node node : definition.nodes()) {
            nodes.putIfAbsent(node.id(), node);
        }
        Set<String> found = new LinkedHashSet<>();
        Set<String> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>();
        todo.add(nodeId);
        while (!todo.isEmpty()) {
            String current = todo.poll();
            if (!seen.add(current)) {
                continue;
            }
            Node node = nodes.get(current);
            if (node == null) {
                if (definition.inputs().containsKey(current)) {
                    found.add(current);
                }
                continue;
            }
            todo.addAll(node.inputs());
        }
        List<String> ordered = new ArrayList<>(definition.inputs().keySet());
        ordered.sort(null);
        ordered.retainAll(found);
        return ordered;
    }
}
