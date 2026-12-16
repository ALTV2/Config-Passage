package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.embedded.EmbeddedDocument;
import dev.configpassage.core.yaml.embedded.JavaScriptConfig;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Пара узлов по одному пути с порядком дочерних элементов в эталоне и цели. */
final class ComparedNode {
    private static final Pattern SIMPLE_KEY = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_-]*");
    final ComparedNode parent;
    final Node key, reference, target;
    final int referenceIndex, targetIndex, depth;
    final String path, referencePath;

    private EmbeddedDocument embeddedTarget;
    private List<ComparedNode> referenceOrder = List.of(), targetOrder;
    private boolean removed, reordered;

    /**
     * Индексы относятся к исходным документам и не меняются при сборке. Путь решения адресует
     * цель, а строка общей таблицы — эталон. Вложенный документ наследует оба пути литерала.
     */
    ComparedNode(ComparedNode parent, Node key, Node reference, Node target, int referenceIndex, int targetIndex) {
        this.parent = parent;
        this.key = key;
        this.reference = reference;
        this.target = target;
        this.referenceIndex = referenceIndex;
        this.targetIndex = targetIndex;
        depth = parent == null ? 0 : parent.depth + 1;

        String segment = segment();
        path = parent == null ? "$" : parent.path + segment;
        referencePath = referencePath(segment);
    }

    /** {@return пара корней, в том числе для документов без значений} */
    static ComparedNode root(Node reference, Node target) {
        return new ComparedNode(null, null, reference, target, 0, 0);
    }

    /** Для вставки в список нет индекса цели. Знак «+» отделяет её от существующего элемента. */
    private String segment() {
        if (key != null) return keySegment(key.value);
        if (!isListItem()) return "";
        return targetIndex < 0 ? "[+" + referenceIndex + "]" : "[" + targetIndex + "]";
    }

    /** Удаление с индексом цели не должно попасть в строку добавления с таким же индексом эталона. */
    private String referencePath(String segment) {
        if (parent == null) return path;
        if (isRemoval()) return parent.referencePath + "[-" + targetIndex + "]";
        if (isListItem() && referenceIndex != targetIndex) return parent.referencePath + "[" + referenceIndex + "]";
        return parent.path.equals(parent.referencePath) ? path : parent.referencePath + segment;
    }

    /** {@return требуется ли решение по новому узлу. Пустой документ отличается от YAML-скаляра null} */
    boolean isAddition() { return reference != null && target == null; }

    /** {@return находится ли узел непосредственно внутри последовательности YAML} */
    boolean isListItem() { return parent != null && parent.reference.kind == Kind.LIST; }

    /** {@return добавляется ли элемент в сопоставленную группу, которая сама занимает одну позицию списка} */
    boolean nestedListAddition() {
        return isAddition() && isListItem() && parent.isListItem() && parent.target != null;
    }

    /** Правило удаления из массива действует только на непарный элемент существующего списка. */
    boolean isRemoval() { return reference == null && isListItem(); }

    /** Порядок с учётом ещё не удалённых элементов нужен и для локального предпросмотра. */
    List<ComparedNode> referenceOrder() { return referenceOrder; }

    /** {@return родитель для вывода YAML-фрагмента. У корня вложенного документа своя область ключей} */
    Node container() { return parent == null || isEmbeddedRoot() ? null : parent.reference; }

    /** Индексы от корня эталона дают единый порядок для разных целей, включая ветки, отсутствующие целиком. */
    int[] referencePosition() {
        int[] position = new int[depth];
        for (ComparedNode node = this; node.parent != null; node = node.parent)
            position[node.depth - 1] = node.referenceIndex;
        return position;
    }

    /** Удаление ключей не зависит от порядка. Непарные элементы списка обрабатывает план миграции. */
    boolean hasAutomaticChange(boolean reorder) {
        if (reference == null) return parent == null && target != null;
        return removed || reorder && (reordered || target != null && needsSpacing());
    }

    /** У поля интервал до ключа и отступ его содержимого задаются разными узлами YAML. */
    private boolean needsSpacing() {
        return target.needsSpacing(reference) || key != null && key.needsSpacing(referenceKey());
    }

    /** {@return ключ из исходного порядка эталона независимо от пропущенных соседей} */
    private Node referenceKey() { return parent.reference.children().get(2 * referenceIndex); }

    /** В копии эталона отдельно редактируются конечные значения и пустые коллекции. */
    boolean editableLeaf() { return reference != null && referenceOrder.isEmpty(); }

    /** Корень вложенного документа связан с узлом внешнего литерала. */
    boolean isEmbeddedRoot() { return parent != null && parent.embeddedTarget != null; }

    /** {@return скрипт, если этот узел хранит обёртку встроенной JS-конфигурации} */
    JavaScriptConfig script() {
        return embeddedTarget instanceof JavaScriptConfig script ? script : null;
    }

    /** Привязывает корень вложенного документа к внешнему полю без лишнего сегмента в пути. */
    void attachLiteral(EmbeddedDocument source, EmbeddedDocument destination) {
        Node current = destination == null ? null : destination.root();
        ComparedNode content = new ComparedNode(this, null, source.root(), current, 0, targetIndex);
        embeddedTarget = destination == null ? source : destination;
        referenceOrder = List.of(content);
    }

    /** Выстраивает второй порядок по известным позициям цели. Новые элементы добавляются в конец. */
    void attachChildren(List<ComparedNode> children, int targetSize) {
        referenceOrder = children;
        targetOrder = new ArrayList<>(Collections.nCopies(targetSize, null));
        int previous = -1;
        for (ComparedNode child : children) {
            if (child.isAddition()) {
                targetOrder.add(child);
                continue;
            }
            reordered |= child.targetIndex < previous;
            previous = child.targetIndex;
            targetOrder.set(previous, child);
        }
        if (reference.kind == Kind.MAP) removed = targetOrder.removeIf(Objects::isNull);
        else if (targetOrder.contains(null)) includeUnmatched(targetSize);
    }

    /**
     * Заполняет пропуски исходными элементами цели. Они сохраняют свои места среди общих
     * элементов, пока пользователь их не удалит. Индексы эталона остаются неизменными.
     */
    private void includeUnmatched(int size) {
        List<ComparedNode> order = new ArrayList<>(targetOrder.size());
        int next = 0;
        for (int i = 0; i < size; i++) {
            if (targetOrder.get(i) == null) {
                ComparedNode extra = new ComparedNode(this, null, null, target.children().get(i),
                        referenceOrder.size() + i, i);
                targetOrder.set(i, extra);
                order.add(extra);
            } else {
                while (referenceOrder.get(next).isAddition()) order.add(referenceOrder.get(next++));
                order.add(referenceOrder.get(next++));
            }
        }
        order.addAll(referenceOrder.subList(next, referenceOrder.size()));
        referenceOrder = order;
    }

    /** Возвращает точечный или экранированный сегмент пути для строкового ключа. */
    private static String keySegment(String name) {
        if (SIMPLE_KEY.matcher(name).matches()) return "." + name;
        return "[\"" + name.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"]";
    }

    /** Собирает результат из решений по дочерним узлам. Совпадение всех детей сохраняет исходный текст цели. */
    Node assemble(Map<ComparedNode, Node> values, boolean reorder, boolean copy, Runnable check) {
        if (isRemoval()) return target;
        boolean omitEmpty = copy || isAddition();
        Node base = target == null ? reference : target;
        if (embeddedTarget != null) return literal(base, values.get(referenceOrder.getFirst()), omitEmpty, check);
        if (targetOrder == null) return reference == null ? null : target;

        List<Node> result = collect(values, reorder);
        if (result.isEmpty() && omitEmpty) return null;
        Node assembled = result.equals(base.children()) ? base : base.withChildren(result);
        return reorder && (parent == null || isEmbeddedRoot()) ? assembled.withSpacing(reference) : assembled;
    }

    /** Не создаёт пустой литерал, когда все поля новой ветки пропустили. Сохраняет обёртку YAML или JS. */
    private Node literal(Node base, Node root, boolean omitEmpty, Runnable check) {
        if (root == null && omitEmpty) return null;
        return root == embeddedTarget.root() ? base : base.withLiteralText(embeddedTarget.replaceRoot(root, check));
    }

    /** Переносит оформление ключа и значения вместе. Пропущенный элемент не оставляет ключа без значения. */
    private List<Node> collect(Map<ComparedNode, Node> values, boolean reorder) {
        List<Node> result = new ArrayList<>();

        for (ComparedNode child : reorder ? referenceOrder : targetOrder) {
            Node value = values.get(child);
            if (value == null) continue;
            if (child.key != null) result.add(reorder ? child.key.withSpacing(child.referenceKey()) : child.key);
            result.add(reorder ? value.withSpacing(child.reference) : value);
        }

        return result;
    }
}
