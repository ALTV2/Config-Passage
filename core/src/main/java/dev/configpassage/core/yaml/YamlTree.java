package dev.configpassage.core.yaml;

import dev.configpassage.core.yaml.YamlDocument.Node;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Итеративный обход и проверка точной структуры распечатанного YAML без рекурсии по вложенности. */
public final class YamlTree {
    /** Сопоставляет ожидаемое и фактическое вхождения по их позиции в дереве. */
    private record NodePair(Node expected, Node actual) {}

    /** {@return все вхождения поддерева в исходном порядке, от родителя к детям} */
    public static List<Node> nodes(Node root) {
        List<Node> ordered = new ArrayList<>();
        Deque<Node> stack = new ArrayDeque<>(List.of(root));

        while (!stack.isEmpty()) {
            Node node = stack.pop();
            ordered.add(node);
            node.children.reversed().forEach(stack::push);
        }

        return ordered;
    }

    /** Проверяет значения, теги и порядок каждого набора детей. Две отсутствующие ветки считаются равными. */
    public static boolean same(Node expected, Node actual) {
        Deque<NodePair> stack = new ArrayDeque<>(List.of(new NodePair(expected, actual)));

        while (!stack.isEmpty()) {
            NodePair pair = stack.pop();
            Node left = pair.expected, right = pair.actual;
            if (left == right) continue;
            if (!sameNode(left, right)) return false;
            for (int i = 0; i < left.children.size(); i++) {
                stack.push(new NodePair(left.children.get(i), right.children.get(i)));
            }
        }

        return true;
    }

    /** Сравнивает свойства двух узлов, оставляя обход их детей внешнему циклу. */
    private static boolean sameNode(Node left, Node right) {
        return left != null && right != null && left.kind == right.kind && left.tag.equals(right.tag)
                && left.value.equals(right.value) && left.children.size() == right.children.size();
    }

    /** Класс содержит только операции обхода. */
    private YamlTree() { }
}
