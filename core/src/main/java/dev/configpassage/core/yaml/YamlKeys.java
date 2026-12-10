package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlDocument.Problem;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static java.util.stream.Collectors.toMap;

/**
 * Назначает значениям идентификаторы в рамках одного сравнения. Равенство учитывает YAML-тег и
 * нормализованное значение. Сигнатура коллекции использует уже вычисленные идентификаторы детей.
 */
public final class YamlKeys {
    /**
     * Сигнатура сопоставляет узлы по типу и содержимому.
     * @param tag полный YAML-тег
     * @param value нормализованный скаляр или идентификаторы детей коллекции
     */
    private record Signature(String tag, Object value) {}
    /**
     * Поле отображения вместе с исходным ключом и значением.
     * @param key узел ключа с его оформлением
     * @param value соответствующее значение
     */
    public record Entry(Node key, Node value) {}

    private final Map<Node, Integer> nodeIds = new IdentityHashMap<>();
    private final Map<Signature, Integer> signatureIds = new HashMap<>();
    private final boolean ignoreListOrder;
    private YamlKeys unordered;

    /** Создаёт индекс типизированных значений с учётом порядка списков. */
    public YamlKeys() {
        this(false);
    }

    /** Задаёт способ учёта вложенных последовательностей в данном индексе. */
    private YamlKeys(boolean ignoreListOrder) {
        this.ignoreListOrder = ignoreListOrder;
    }

    /** Возвращает идентификатор содержимого при любой перестановке вложенных списков, сохраняя число повторов. */
    public int unorderedId(Node node) {
        if (unordered == null) unordered = new YamlKeys(true);
        return unordered.id(node);
    }

    /**
     * Индексирует поля отображения по строковым ключам в порядке исходного текста.
     * @param node отображение, другой вид узла либо {@code null}
     * @return изменяемая упорядоченная таблица полей. Для узла другого вида она пуста
     * @throws Problem если два ключа имеют одинаковое строковое значение
     */
    public static Map<String, Entry> entries(Node node) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        if (node == null || node.kind != Kind.MAP) return entries;
        for (int i = 0; i < node.children.size(); i += 2) {
            Node key = node.children.get(i);
            Entry previous = entries.put(key.value, new Entry(key, node.children.get(i + 1)));
            if (previous != null)
                throw new Problem(key.line, 1, "Повторяющийся ключ отображения · строки " + previous.key.line + " и " + key.line);
        }

        return entries;
    }

    /**
     * Вычисляет идентификатор значения для сопоставления списков. Обходит дерево снизу вверх,
     * сохраняя типы скаляров и игнорируя порядок строковых ключей отображения.
     * @param root корень сравниваемого значения
     * @return общий идентификатор эквивалентных значений
     */
    public int id(Node root) {
        if (nodeIds.containsKey(root)) return nodeIds.get(root);
        for (Node node : YamlTree.nodes(root).reversed()) {
            Signature signature = new Signature(node.tag, signatureValue(node));
            nodeIds.put(node, signatureIds.computeIfAbsent(signature, ignored -> signatureIds.size()));
        }

        return nodeIds.get(root);
    }

    /**
     * {@return скаляр, список идентификаторов, их частоты для списка без учёта порядка
     * или пары идентификаторов полей отображения}
     * @param node узел с обработанными детьми
     */
    private Object signatureValue(Node node) {
        if (node.kind == Kind.SCALAR) return YamlScalars.normalized(node);
        if (node.kind == Kind.LIST) {
            if (ignoreListOrder) return node.children.stream().collect(toMap(nodeIds::get, child -> 1, Integer::sum));
            return node.children.stream().map(nodeIds::get).toList();
        }
        Map<Integer, Integer> pairs = new HashMap<>();

        for (int i = 0; i < node.children.size(); i += 2) {
            pairs.put(nodeIds.get(node.children.get(i)), nodeIds.get(node.children.get(i + 1)));
        }

        return pairs;
    }
}
