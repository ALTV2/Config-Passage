package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.migration.matching.SequenceAlignment;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.embedded.EmbeddedDocument;
import dev.configpassage.core.yaml.embedded.EmbeddedYaml;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Сопоставляет один уровень дерева за шаг. Индексы содержимого и разобранных литералов
 * живут ровно один обход, поэтому готовый план не удерживает их между предпросмотрами.
 */
final class NodeComparison {
    private final YamlKeys keys = new YamlKeys();
    private final EmbeddedYaml embedded = new EmbeddedYaml();
    private final String placeholder;
    private final Runnable check;

    /** Использует заглушку текущего проекта и общую для обхода проверку отмены. */
    NodeComparison(String placeholder, Runnable check) {
        this.placeholder = placeholder;
        this.check = check;
    }

    /**
     * Общие коллекции сравниваются поэлементно. В новой ветке можно раскрыть поля объекта,
     * но добавление массива или его элемента всегда остаётся одним решением.
     */
    void expand(ComparedNode node, boolean separateKeys, boolean expandIdentical) {
        Node source = node.reference;
        Node target = node.target;
        if (source == null || target != null && source.kind != target.kind) return;
        if (target == null && (!separateKeys || node.isListItem())) return;

        if (source.kind == Kind.MAP) fields(node);
        else if (source.kind == Kind.LIST && target != null) items(node);
        else if (source.isLiteralString()) literal(node, expandIdentical);
    }

    /** Сохраняет тип вложенного документа. Обычный текст и разные форматы остаются значениями цели. */
    private void literal(ComparedNode node, boolean expandIdentical) {
        Node target = node.target;
        if (target != null && (!target.isLiteralString() || !expandIdentical && node.reference.value.equals(target.value)))
            return;
        EmbeddedDocument source = embedded.document(node.reference, check);
        if (source == null) return;
        if (target == null) {
            if (source.root().kind == Kind.MAP && !source.root().children().isEmpty()) node.attachLiteral(source, null);
            return;
        }
        EmbeddedDocument current = embedded.document(target, check);
        if (current != null && source.getClass() == current.getClass()) node.attachLiteral(source, current);
    }

    /** Ключи уже проверены парсером на уникальность. Для сопоставления достаточно одного индекса цели. */
    private void fields(ComparedNode node) {
        List<Node> source = node.reference.children();
        List<Node> target = node.target == null ? List.of() : node.target.children();
        Map<String, Integer> positions = new HashMap<>();
        for (int i = 0; i < target.size(); i += 2) positions.put(target.get(i).value, i);

        List<ComparedNode> fields = new ArrayList<>(source.size() / 2);
        for (int i = 0; i < source.size(); i += 2) {
            check.run();
            Node key = source.get(i);
            Integer index = positions.get(key.value);
            fields.add(index == null ? new ComparedNode(node, key, source.get(i + 1), null, i / 2, -1)
                    : new ComparedNode(node, target.get(index), source.get(i + 1), target.get(index + 1), i / 2, index / 2));
        }
        node.attachChildren(fields, target.size() / 2);
    }

    /** Для копии файла индексы известны заранее. В остальных списках ищем содержательные соответствия. */
    private void items(ComparedNode node) {
        List<Node> source = node.reference.children();
        List<Node> target = node.target.children();
        int[] positions = node.reference == node.target ? null
                : SequenceAlignment.match(source, target, keys, embedded, placeholder, check);
        List<ComparedNode> items = new ArrayList<>(source.size());
        for (int i = 0; i < source.size(); i++) {
            check.run();
            int index = positions == null ? i : positions[i];
            items.add(new ComparedNode(node, null, source.get(i), index < 0 ? null : target.get(index), i, index));
        }
        node.attachChildren(items, target.size());
    }
}
