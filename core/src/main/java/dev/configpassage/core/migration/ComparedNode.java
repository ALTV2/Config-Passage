package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.migration.matching.SequenceAlignment;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.embedded.EmbeddedDocument;
import dev.configpassage.core.yaml.embedded.JavaScriptConfig;
import dev.configpassage.core.yaml.embedded.EmbeddedYaml;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Пара узлов по одному пути с порядком дочерних элементов в эталоне и цели. */
final class ComparedNode {
    private static final Pattern SIMPLE_KEY = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_-]*");
    final String path;
    final Node key, reference, target;
    final int targetIndex;
    int referenceIndex;
    ComparedNode parent;
    private EmbeddedDocument embeddedTarget;
    private boolean removed, reordered;
    private List<ComparedNode> referenceOrder = List.of(), targetOrder;

    /** Сохраняет путь решения и ключ поля. В последовательности и у корня ключ отсутствует. */
    private ComparedNode(String path, Node key, Node reference, Node target, int targetIndex) {
        this.path = path;
        this.key = key;
        this.reference = reference;
        this.target = target;
        this.targetIndex = targetIndex;
    }

    /** {@return пара корней, в том числе для документа без значений} */
    static ComparedNode root(Node reference, Node target) {
        return new ComparedNode("$", null, reference, target, 0);
    }

    /** {@return требуется ли решение по новому узлу. Пустой документ отличается от YAML-скаляра null} */
    boolean isAddition() {
        return reference != null && target == null;
    }

    /** {@return находится ли узел непосредственно внутри последовательности YAML} */
    boolean isListItem() {
        return parent != null && parent.reference.kind == Kind.LIST;
    }

    /** {@return добавляется ли элемент в сопоставленную группу, которая сама занимает одну позицию списка} */
    boolean nestedListAddition() {
        return isAddition() && isListItem() && parent.isListItem() && parent.target != null;
    }

    /** Правило удаления из массива действует только на непарный элемент существующего списка. */
    boolean isRemoval() {
        return reference == null && isListItem();
    }

    /** Порядок с учётом ещё не удалённых элементов нужен и для локального предпросмотра. */
    List<ComparedNode> referenceOrder() {
        return referenceOrder;
    }

    /** Спускается в общие коллекции и встроенные документы. Общие конечные значения сохраняются из цели. */
    List<ComparedNode> compare(YamlKeys keys, EmbeddedYaml embedded, boolean expandIdentical, String placeholder, Runnable check) {
        if (reference == null || target == null || reference.kind != target.kind) return List.of();
        if (reference.kind == Kind.SCALAR) {
            if (reference.isLiteralString() && target.isLiteralString() && (expandIdentical || !reference.value.equals(target.value)))
                expandLiteral(embedded, check);
        } else {
            referenceOrder = reference.kind == Kind.MAP ? fields(check) : items(keys, embedded, placeholder, check);
            indexChildren();
        }

        return referenceOrder;
    }

    /**
     * Раскрывает только новые непустые объекты. Элемент массива остаётся одним решением, даже если
     * это объект. Для литерала сохраняет исходную обёртку, отступы и тип вложенного документа.
     */
    List<ComparedNode> newFields(EmbeddedYaml embedded, Runnable check) {
        if (isListItem()) return List.of();
        if (nonEmptyMap(reference)) {
            referenceOrder = fields(check);
            indexChildren();
        } else if (reference.isLiteralString()) {
            EmbeddedDocument source = embedded.document(reference, check);
            if (source != null && nonEmptyMap(source.root())) attachLiteral(source, null);
        }
        return referenceOrder;
    }

    /** Пустой объект нужно предложить целиком, иначе у него не останется ни одной строки. */
    private static boolean nonEmptyMap(Node node) {
        return node.kind == Kind.MAP && !node.children().isEmpty();
    }

    /** Индексы от корня эталона дают единый порядок для разных целей, включая ветки, отсутствующие целиком. */
    int[] referencePosition() {
        int depth = 0;
        for (ComparedNode node = this; node.parent != null; node = node.parent) depth++;
        int[] position = new int[depth];
        for (ComparedNode node = this; node.parent != null; node = node.parent) position[--depth] = node.referenceIndex;
        return position;
    }

    /** Для общей строки берём путь эталона. Отдельный сегмент [-i] отличает удаление по индексу цели
     * от добавления или правки по совпавшему индексу эталона. В интерфейсе показан реальный путь цели. */
    String referencePath() {
        if (isRemoval()) return parent.referencePath() + "[-" + targetIndex + "]";
        Deque<String> segments = new ArrayDeque<>();

        for (ComparedNode part = this; part.parent != null; part = part.parent) {
            if (!part.isEmbeddedRoot())
                segments.push(part.key == null ? "[" + part.referenceIndex + "]" : keySegment(part.key.value));
        }

        return "$" + String.join("", segments);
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
    private Node referenceKey() {
        return parent.reference.children().get(2 * referenceIndex);
    }

    /** В копии эталона отдельно редактируются конечные значения и пустые коллекции. */
    boolean editableLeaf() {
        return reference != null && referenceOrder.isEmpty();
    }

    /** Корень вложенного документа связан с узлом внешнего литерала. */
    boolean isEmbeddedRoot() {
        return parent != null && parent.embeddedTarget != null;
    }

    /** {@return скрипт, если этот узел хранит обёртку встроенной JS-конфигурации} */
    JavaScriptConfig script() {
        return embeddedTarget instanceof JavaScriptConfig script ? script : null;
    }

    /** Продолжает обход внутри двух литералов с коллекциями, оставляя внешний путь и тип результата. */
    private void expandLiteral(EmbeddedYaml embedded, Runnable check) {
        EmbeddedDocument source = embedded.document(reference, check);
        EmbeddedDocument destination = embedded.document(target, check);
        if (source == null || destination == null || source.getClass() != destination.getClass()) return;
        attachLiteral(source, destination);
    }

    /** Привязывает корень вложенного документа к внешнему полю без лишнего сегмента в пути. */
    private void attachLiteral(EmbeddedDocument source, EmbeddedDocument destination) {
        Node current = destination == null ? null : destination.root();
        ComparedNode content = new ComparedNode(path, null, source.root(), current, targetIndex);
        content.parent = this;
        embeddedTarget = destination == null ? source : destination;
        referenceOrder = List.of(content);
    }

    /** Выстраивает второй порядок по известным позициям цели. Новые элементы добавляются в конец. */
    private void indexChildren() {
        int size = target == null ? 0 : target.children().size();
        if (target != null && target.kind == Kind.MAP) size /= 2;
        targetOrder = new ArrayList<>(Collections.nCopies(size, null));
        int previous = -1;

        for (int i = 0; i < referenceOrder.size(); i++) {
            ComparedNode child = referenceOrder.get(i);
            child.parent = this;
            child.referenceIndex = i;
            if (child.target == null) {
                targetOrder.add(child);
            } else {
                // Новые элементы не сдвигают позиции при проверке порядка общих соседей.
                reordered |= child.targetIndex < previous;
                previous = child.targetIndex;
                targetOrder.set(child.targetIndex, child);
            }
        }
        if (reference.kind == Kind.MAP) removed = targetOrder.removeIf(Objects::isNull);
        else if (targetOrder.contains(null)) includeUnmatched(size);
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
                ComparedNode extra = new ComparedNode(path + "[" + i + "]", null, null, target.children().get(i), i);
                extra.parent = this;
                extra.referenceIndex = referenceOrder.size() + i;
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

    /** Объединяет поля по строковому ключу. Ключ и его комментарии для общей записи берутся из цели. */
    private List<ComparedNode> fields(Runnable check) {
        Map<String, YamlKeys.Entry> referenceFields = YamlKeys.entries(reference);
        Map<String, YamlKeys.Entry> targetFields = target == null ? Map.of() : YamlKeys.entries(target);
        Map<String, Integer> targetPositions = new HashMap<>();

        for (String name : targetFields.keySet()) targetPositions.put(name, targetPositions.size());
        List<ComparedNode> fields = new ArrayList<>(referenceFields.size());

        for (YamlKeys.Entry referenceField : referenceFields.values()) {
            check.run();
            String name = referenceField.key().value;
            YamlKeys.Entry targetField = targetFields.get(name);
            Node key = targetField == null ? referenceField.key() : targetField.key();
            fields.add(new ComparedNode(path + keySegment(name), key, referenceField.value(),
                    targetField == null ? null : targetField.value(), targetPositions.getOrDefault(name, -1)));
        }

        return fields;
    }

    /** Возвращает точечный или экранированный сегмент пути для строкового ключа. */
    static String keySegment(String name) {
        if (SIMPLE_KEY.matcher(name).matches()) return "." + name;
        return "[\"" + name.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"]";
    }

    /** Привязывает пути к исходным индексам цели. Для вставок использует индекс эталона с префиксом «+». */
    private List<ComparedNode> items(YamlKeys keys, EmbeddedYaml embedded, String placeholder, Runnable check) {
        List<Node> referenceItems = reference.children();
        List<Node> targetItems = target.children();
        int[] targetIndices = reference == target ? null
                : SequenceAlignment.match(referenceItems, targetItems, keys, embedded, placeholder, check);
        List<ComparedNode> items = new ArrayList<>();

        for (int i = 0; i < referenceItems.size(); i++) {
            int targetIndex = targetIndices == null ? i : targetIndices[i];
            Node targetItem = targetIndex < 0 ? null : targetItems.get(targetIndex);
            String suffix = targetIndex < 0 ? "[+" + i + "]" : "[" + targetIndex + "]";
            items.add(new ComparedNode(path + suffix, null, referenceItems.get(i), targetItem, targetIndex));
        }

        return items;
    }

    /** Собирает результат из решений по дочерним узлам. Совпадение всех детей сохраняет исходный текст цели. */
    Node assemble(Map<ComparedNode, Node> values, boolean reorder, boolean copy, Runnable check) {
        // До обычной сборки непарный элемент доходит только при выборе «Не удалять».
        if (isRemoval()) return target;
        // Пустой родитель пропущенных полей нужен лишь там, где он уже был в целевом файле.
        boolean omitEmpty = copy || isAddition();
        Node base = target == null ? reference : target;
        if (embeddedTarget != null) {
            Node root = values.get(referenceOrder.getFirst());
            if (root == null && omitEmpty) return null;
            return root == embeddedTarget.root() ? base : base.withLiteralText(embeddedTarget.replaceRoot(root, check));
        }
        if (targetOrder == null) return reference == null ? null : target;
        List<Node> result = new ArrayList<>();

        for (ComparedNode child : reorder ? referenceOrder : targetOrder) {
            Node value = values.get(child);
            if (value == null) continue;
            if (child.key != null) result.add(reorder ? child.key.withSpacing(child.referenceKey()) : child.key);
            result.add(reorder ? value.withSpacing(child.reference) : value);
        }

        if (result.isEmpty() && omitEmpty) return null;
        Node assembled = result.equals(base.children()) ? base : base.withChildren(result);
        return reorder && (parent == null || isEmbeddedRoot()) ? assembled.withSpacing(reference) : assembled;
    }
}
