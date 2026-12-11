package dev.configpassage.core.yaml.embedded;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Разбирает коллекции в литеральных строках один раз на план. Проекции используются только для сопоставления. */
public final class EmbeddedYaml {
    private final Map<Node, EmbeddedDocument> documents = new IdentityHashMap<>();
    private final Map<Node, Node> expandedNodes = new IdentityHashMap<>();

    /** Кэширует результат разбора по исходному узлу, включая null для текста без вложенной коллекции. */
    public EmbeddedDocument document(Node value, Runnable check) {
        if (!value.isLiteralString()) return null;
        if (!documents.containsKey(value)) documents.put(value, parse(value.value, check));
        return documents.get(value);
    }

    /** Код с вычислениями не передаётся YAML-парсеру даже при ошибке разбора статических данных. */
    private static EmbeddedDocument parse(String text, Runnable check) {
        if (JavaScriptConfig.recognizes(text)) return JavaScriptConfig.parse(text, check);
        YamlDocument doc = parseCollection(text, check);
        return doc == null ? null : new YamlLayout(text, doc);
    }

    /** Возвращает вложенный документ с коллекцией в корне или null для остальных литералов. */
    public static YamlDocument parseCollection(String text, Runnable check) {
        try {
            YamlDocument doc = YamlDocument.parse(text, check);
            return doc.root == null || doc.root.kind == Kind.SCALAR ? null : doc;
        } catch (YamlDocument.Problem ignored) {
            return null;
        }
    }

    /** Для поиска соответствий раскрывает литералы, включая вложенные. Обход итеративный, снизу вверх. */
    public Node view(Node root, Runnable check) {
        if (!needsExpansion(root)) return expanded(root);

        for (Node node : visitOrder(root, check).reversed()) {
            check.run();
            expandedNodes.put(node, expandedContent(node, check));
        }

        return expandedNodes.get(root);
    }

    /** Определяет порядок обхода без рекурсии. В отображении разворачивает только значения, сохраняя строковые ключи. */
    private List<Node> visitOrder(Node root, Runnable check) {
        Deque<Node> pending = new ArrayDeque<>(List.of(root));
        List<Node> visitOrder = new ArrayList<>();

        while (!pending.isEmpty()) {
            check.run();
            Node node = pending.pop();
            if (!needsExpansion(node)) continue;
            visitOrder.add(node);
            Node content = contents(node, check);
            List<Node> children = content.children();
            if (content.kind == Kind.MAP) {
                for (int i = 1; i < children.size(); i += 2) pending.push(children.get(i));
            } else children.forEach(pending::push);
        }

        return visitOrder;
    }

    /** Для коллекции и литерала нужна проекция только при первом посещении в рамках плана. */
    private boolean needsExpansion(Node node) {
        return !expandedNodes.containsKey(node) && (node.kind != Kind.SCALAR || node.isLiteralString());
    }

    /** Подставляет готовые проекции дочерних узлов. Если дети прежние, сохраняет исходный YAML-узел. */
    private Node expandedContent(Node node, Runnable check) {
        Node content = contents(node, check);
        List<Node> children = content.children();
        if (children.stream().noneMatch(child -> expanded(child) != child)) return content;
        return content.withChildren(children.stream().map(this::expanded).toList());
    }

    /** Возвращает раскрытый литерал или прежнее значение для обычных скаляров и ключей. */
    private Node expanded(Node node) {
        return expandedNodes.getOrDefault(node, node);
    }

    /** {@return корень вложенной коллекции или само исходное значение} */
    private Node contents(Node node, Runnable check) {
        EmbeddedDocument embedded = document(node, check);
        return embedded == null ? node : embedded.root();
    }
}
