package dev.configpassage.core.migration.matching;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.YamlLayout;
import dev.configpassage.core.yaml.embedded.EmbeddedYaml;
import dev.configpassage.core.yaml.embedded.JavaScriptConfig;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.snakeyaml.engine.v2.nodes.Tag;

/** Сопоставление одного списка. Подтверждённые пары никогда не пересматриваются следующей фазой. */
public final class SequenceAlignment {
    final int[] targetIndices;
    private final String placeholder;
    private final BitSet matchedTargets = new BitSet();

    /** Изначально каждому элементу эталона соответствует пустая позиция −1. */
    private SequenceAlignment(int size, String placeholder) {
        this.placeholder = placeholder;
        targetIndices = new int[size];
        Arrays.fill(targetIndices, -1);
    }

    /** Возвращает индекс цели для каждого элемента эталона. Приоритет имеют полные совпадения. */
    static int[] match(List<Node> reference, List<Node> target, YamlKeys keys, Runnable check) {
        return match(reference, target, keys, new EmbeddedYaml(), check);
    }

    /** Возвращает для каждого элемента эталона индекс цели или −1. Учитывает поля внутри YAML-литералов. */
    public static int[] match(List<Node> reference, List<Node> target, YamlKeys keys, EmbeddedYaml embedded, Runnable check) {
        return match(reference, target, keys, embedded, Choice.PLACEHOLDER_TEXT, check);
    }

    /**
     * Находит соответствия последовательно: сначала точные значения, затем уникальные объекты,
     * затем элементы на однозначных позициях между совпавшими соседями. Заглушки обрабатываются последними.
     *
     * @param reference элементы списка в эталоне
     * @param target исходные элементы списка в цели
     * @param keys общий индекс типизированных значений одного сравнения
     * @param embedded проекции YAML внутри литералов
     * @param placeholder настроенная строка, оставленная вместо значения на прошлом запуске
     * @param check проверка отмены во время поиска
     * @return для каждого индекса эталона соответствующий индекс цели либо -1 для нового элемента
     */
    public static int[] match(List<Node> reference, List<Node> target, YamlKeys keys, EmbeddedYaml embedded,
                              String placeholder, Runnable check) {
        SequenceAlignment pairs = new SequenceAlignment(reference.size(), placeholder);
        if (reference.isEmpty() || target.isEmpty()) return pairs.targetIndices;
        pairs.matchCompatibleItems(reference, target, keys, embedded, check);
        pairs.matchPlaceholders(target, check);
        return pairs.targetIndices;
    }

    /** Сначала разделяет языки и внешние типы. Внутри однородной группы действуют общие правила сравнения. */
    private void matchCompatibleItems(List<Node> reference, List<Node> target, YamlKeys keys,
                                      EmbeddedYaml embedded, Runnable check) {
        Predicate<Node> script = node -> node.isLiteralString() && JavaScriptConfig.recognizes(node.value);
        Predicate<Node> yaml = node -> embedded.document(node, check) instanceof YamlLayout;
        Predicate<Node> scalar = node -> node.kind == Kind.SCALAR;

        if (contains(reference, target, script) && contains(reference, target, yaml)) {
            matchForm(reference, target, script, keys, embedded, check);
            matchForm(reference, target, yaml, keys, embedded, check);
            matchForm(reference, target, script.or(yaml).negate(), keys, embedded, check);
            matchOpaqueText(reference, target, embedded, check);
        } else if (contains(reference, target, scalar.negate())
                && contains(reference, target, node -> embedded.document(node, check) != null)) {
            matchForm(reference, target, scalar, keys, embedded, check);
            matchForm(reference, target, scalar.negate(), keys, embedded, check);
        } else {
            matchValues(reference, target, keys, embedded, check);
        }
    }

    /** Проверяет обе стороны, в том числе когда в эталоне остался только один из двух языков. */
    private static boolean contains(List<Node> reference, List<Node> target, Predicate<Node> condition) {
        return Stream.concat(reference.stream(), target.stream()).anyMatch(condition);
    }

    /** Если у одной строки нет доступной структуры, сохраняет значение цели по прежним правилам для скаляров. */
    private void matchOpaqueText(List<Node> reference, List<Node> target, EmbeddedYaml embedded, Runnable check) {
        matchGaps(target.size(), check, (i, j, single) -> {
            Node left = reference.get(i), right = target.get(j);
            return left.kind == Kind.SCALAR && right.kind == Kind.SCALAR && !isPlaceholder(right)
                    && (embedded.document(left, check) == null || embedded.document(right, check) == null);
        });
    }

    /** Сначала ищет равные объекты и надёжные признаки, затем рассматривает соседние незанятые позиции. */
    private void matchValues(List<Node> reference, List<Node> target, YamlKeys keys, EmbeddedYaml embedded, Runnable check) {
        List<Node> referenceViews = reference.stream().map(node -> embedded.view(node, check)).toList();
        List<Node> targetViews = target.stream().map(node -> embedded.view(node, check)).toList();
        matchEqual(referenceViews, targetViews, keys, check);
        if (matchedTargets.cardinality() == Math.min(referenceViews.size(), targetViews.size())) return;

        matchUnique(uniqueContents(referenceViews, keys, check), uniqueContents(targetViews, keys, check));
        BiPredicate<Integer, Integer> bothUnidentified = ObjectIdentity.match(referenceViews, targetViews, keys, this, check);
        matchGaps(target.size(), check, (i, j, single) -> !isPlaceholder(target.get(j)) && canMatchByPosition(
                reference.get(i), target.get(j), referenceViews.get(i), targetViews.get(j), single, bothUnidentified.test(i, j)));
    }

    /** Сопоставляет элементы одной формы, чтобы равные деревья разных языков не вытесняли друг друга. */
    private void matchForm(List<Node> reference, List<Node> target, Predicate<Node> include, YamlKeys keys,
                           EmbeddedYaml embedded, Runnable check) {
        List<Integer> referencePositions = positions(reference, include);
        List<Integer> targetPositions = positions(target, include);
        if (referencePositions.isEmpty() || targetPositions.isEmpty()) return;

        List<Node> referenceItems = referencePositions.stream().map(reference::get).toList();
        List<Node> targetItems = targetPositions.stream().map(target::get).toList();
        SequenceAlignment subset = new SequenceAlignment(referenceItems.size(), placeholder);
        subset.matchValues(referenceItems, targetItems, keys, embedded, check);

        for (int i = 0; i < subset.targetIndices.length; i++) {
            int targetIndex = subset.targetIndices[i];
            if (targetIndex >= 0) link(referencePositions.get(i), targetPositions.get(targetIndex));
        }
    }

    /** Возвращает исходные индексы элементов выбранной внешней формы. */
    private static List<Integer> positions(List<Node> nodes, Predicate<Node> include) {
        return IntStream.range(0, nodes.size()).filter(index -> include.test(nodes.get(index))).boxed().toList();
    }

    /** Связывает равные YAML-значения, расходуя повторные вхождения в порядке цели. */
    private void matchEqual(List<Node> reference, List<Node> target, YamlKeys keys, Runnable check) {
        Map<Integer, ArrayDeque<Integer>> positions = new HashMap<>();

        for (int i = 0; i < target.size(); i++) {
            check.run();
            positions.computeIfAbsent(keys.id(target.get(i)), unused -> new ArrayDeque<>()).add(i);
        }
        for (int i = 0; i < reference.size(); i++) {
            check.run();
            Deque<Integer> queue = positions.get(keys.id(reference.get(i)));
            if (queue != null && !queue.isEmpty()) link(i, queue.remove());
        }
    }

    /** Проверяет, что обе позиции известны и всё ещё доступны. */
    boolean available(int source, int target) {
        return source >= 0 && target >= 0 && targetIndices[source] < 0 && !matchedTargets.get(target);
    }

    /** Фиксирует пару свободных позиций, отмечая индекс цели для последующих фаз. */
    void link(int source, int target) {
        targetIndices[source] = target;
        matchedTargets.set(target);
    }

    /** Соединяет уникальные позиции с одинаковой сигнатурой на обеих сторонах. Повторы имеют индекс −1. */
    <T> void matchUnique(Map<T, Integer> left, Map<T, Integer> right) {
        left.forEach((value, i) -> {
            int j = right.getOrDefault(value, -1);
            if (available(i, j)) link(i, j);
        });
    }

    /** Индексирует коллекции по содержимому независимо от вложенных перестановок. */
    private static Map<Integer, Integer> uniqueContents(List<Node> items, YamlKeys keys, Runnable check) {
        Map<Integer, Integer> result = new HashMap<>();

        for (int i = 0; i < items.size(); i++) {
            check.run();
            Node item = items.get(i);
            if (item.kind != Kind.SCALAR) result.merge(keys.unorderedId(item), i, (first, duplicate) -> -1);
        }

        return result;
    }

    /** Если лишь одна строка распознана как коллекция, обе сопоставляются как обычные скаляры.
     * Для двух распознанных коллекций сохраняются правила сопоставления их содержимого. */
    private static boolean canMatchByPosition(Node reference, Node target, Node referenceView, Node targetView,
                                              boolean single, boolean bothUnidentified) {
        if (reference.kind == Kind.SCALAR && target.kind == Kind.SCALAR
                && (referenceView.kind == Kind.SCALAR || targetView.kind == Kind.SCALAR))
            return true;
        if (!single) return false;
        if (referenceView.kind == Kind.MAP && targetView.kind == Kind.MAP && bothUnidentified
                && !Collections.disjoint(YamlKeys.entries(referenceView).keySet(), YamlKeys.entries(targetView).keySet()))
            return true;
        return referenceView.kind == Kind.LIST && targetView.kind == Kind.LIST
                || referenceView != reference && targetView != target && bothUnidentified;
    }

    /** Возвращает заглушки на их позиции после сопоставления реальных значений, в том числе при смене типа узла. */
    private void matchPlaceholders(List<Node> target, Runnable check) {
        if (target.stream().noneMatch(this::isPlaceholder)) return;
        matchGaps(target.size(), check, (i, j, single) -> isPlaceholder(target.get(j)));
        // При сохранении порядка цели новые элементы были добавлены в конец и могут оказаться вне исходных промежутков.
        List<Integer> placeholders = new ArrayList<>();

        for (int j = matchedTargets.nextClearBit(0); j < target.size(); j = matchedTargets.nextClearBit(j + 1)) {
            check.run();
            if (!isPlaceholder(target.get(j))) return;
            placeholders.add(j);
        }
        List<Integer> remaining = IntStream.range(0, targetIndices.length).filter(i -> targetIndices[i] < 0).boxed().toList();
        if (remaining.size() == placeholders.size())
            for (int i = 0; i < remaining.size(); i++) link(remaining.get(i), placeholders.get(i));
    }

    /** {@return является ли значение строковой заглушкой, записываемой при выборе PLACEHOLDER} */
    private boolean isPlaceholder(Node node) {
        return Tag.STR.getValue().equals(node.tag) && (placeholder.equals(node.value) || Choice.PLACEHOLDER_TEXT.equals(node.value));
    }

    /** Решает, однозначна ли пара на одинаковом смещении между уже закреплёнными соседями. */
    private interface PositionMatch {
        /** Проверяет пару индексов между совпавшими соседями. Флаг single означает один элемент с каждой стороны. */
        boolean accepts(int source, int target, boolean single);
    }

    /** Сравнивает позиции только между соседями, встречающимися в том же порядке в обоих списках. */
    private void matchGaps(int targetSize, Runnable check, PositionMatch position) {
        matchedTargets.set(targetSize); // Правая граница последнего участка.
        int sourceStart = 0, targetStart = 0;

        for (int i = 0; i <= targetIndices.length; i++) {
            check.run();
            int end = i == targetIndices.length ? targetSize : targetIndices[i];
            if (end < 0) continue;
            if (i > sourceStart && matchedTargets.nextSetBit(targetStart) == end) {
                int size = Math.min(i - sourceStart, end - targetStart);
                boolean single = i - sourceStart == 1 && end - targetStart == 1;
                for (int offset = 0; offset < size; offset++) {
                    if (position.accepts(sourceStart + offset, targetStart + offset, single))
                        link(sourceStart + offset, targetStart + offset);
                }
            }
            sourceStart = i + 1;
            targetStart = end + 1;
        }
    }
}
