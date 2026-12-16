package dev.configpassage.core.migration.matching;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import dev.configpassage.core.yaml.YamlLayout;
import dev.configpassage.core.yaml.embedded.EmbeddedYaml;
import dev.configpassage.core.yaml.embedded.JavaScriptConfig;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.snakeyaml.engine.v2.nodes.Tag;

/**
 * Сначала ищет одинаковые элементы, затем сравнивает содержимое без учёта порядка и признаки объектов.
 * Позиции используются в оставшихся промежутках между парами. Равнозначные повторы
 * можно вернуть на исходные места, если при этом не теряется ни одно соответствие.
 */
public final class SequenceAlignment {
    private final YamlKeys keys;
    private final EmbeddedYaml embedded;
    private final String placeholder;
    private final Runnable check;

    /** Все подгруппы списка используют общий индекс содержимого, кэш литералов и проверку отмены. */
    private SequenceAlignment(YamlKeys keys, EmbeddedYaml embedded, String placeholder, Runnable check) {
        this.keys = keys;
        this.embedded = embedded;
        this.placeholder = placeholder;
        this.check = check;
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
     * Сначала сопоставляет точные значения, затем объекты с уникальными признаками,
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
        SequenceAlignment matcher = new SequenceAlignment(keys, embedded, placeholder, check);
        MatchedItems pairs = new MatchedItems(reference.size(), target.size(), check);
        if (!reference.isEmpty() && !target.isEmpty()) {
            matcher.matchCompatibleItems(reference, target, pairs);
            matcher.matchPlaceholders(target, pairs);
        }
        return pairs.targetIndices;
    }

    /** Сначала разделяет языки и внешние типы. Внутри однородной группы действуют общие правила сравнения. */
    private void matchCompatibleItems(List<Node> reference, List<Node> target, MatchedItems pairs) {
        Predicate<Node> script = node -> node.isLiteralString() && JavaScriptConfig.recognizes(node.value);
        Predicate<Node> yaml = node -> embedded.document(node, check) instanceof YamlLayout;
        Predicate<Node> scalar = node -> node.kind == Kind.SCALAR;

        if (contains(reference, target, script) && contains(reference, target, yaml)) {
            matchForm(reference, target, script, pairs);
            matchForm(reference, target, yaml, pairs);
            matchForm(reference, target, script.or(yaml).negate(), pairs);
            matchOpaqueText(reference, target, pairs);
        } else if (contains(reference, target, scalar.negate())
                && contains(reference, target, node -> embedded.document(node, check) != null)) {
            matchForm(reference, target, scalar, pairs);
            matchForm(reference, target, scalar.negate(), pairs);
        } else {
            matchValues(reference, target, pairs);
        }
    }

    /** Проверяет обе стороны, в том числе когда в эталоне остался только один из двух языков. */
    private static boolean contains(List<Node> reference, List<Node> target, Predicate<Node> condition) {
        return Stream.concat(reference.stream(), target.stream()).anyMatch(condition);
    }

    /** Если у одной строки нет доступной структуры, сохраняет значение цели по прежним правилам для скаляров. */
    private void matchOpaqueText(List<Node> reference, List<Node> target, MatchedItems pairs) {
        pairs.matchGaps((i, j, single) -> {
            Node left = reference.get(i), right = target.get(j);
            return left.kind == Kind.SCALAR && right.kind == Kind.SCALAR && !isPlaceholder(right)
                    && (embedded.document(left, check) == null || embedded.document(right, check) == null);
        });
    }

    /** Сначала ищет равные объекты и надёжные признаки, затем рассматривает соседние незанятые позиции. */
    private void matchValues(List<Node> reference, List<Node> target, MatchedItems pairs) {
        List<Node> referenceViews = reference.stream().map(node -> embedded.view(node, check)).toList();
        List<Node> targetViews = target.stream().map(node -> embedded.view(node, check)).toList();
        pairs.matchEqual(referenceViews, targetViews, keys);
        if (pairs.complete()) return;

        pairs.matchUnique(uniqueContents(referenceViews), uniqueContents(targetViews));
        BiPredicate<Integer, Integer> bothUnidentified = ObjectIdentity.match(referenceViews, targetViews, keys, pairs, check);
        MatchedItems.PositionMatch position = (i, j, single) -> !isPlaceholder(target.get(j)) && canMatchByPosition(
                reference.get(i), target.get(j), referenceViews.get(i), targetViews.get(j), single, bothUnidentified.test(i, j));
        if (pairs.canKeepOrder(referenceViews, targetViews, keys, position)) {
            for (int i = 0; i < target.size(); i++) pairs.link(i, i);
        } else pairs.matchGaps(position);
    }

    /** Сопоставляет элементы одной формы, чтобы равные деревья разных языков не вытесняли друг друга. */
    private void matchForm(List<Node> reference, List<Node> target, Predicate<Node> include, MatchedItems pairs) {
        List<Integer> referencePositions = positions(reference, include);
        List<Integer> targetPositions = positions(target, include);
        if (referencePositions.isEmpty() || targetPositions.isEmpty()) return;

        List<Node> referenceItems = referencePositions.stream().map(reference::get).toList();
        List<Node> targetItems = targetPositions.stream().map(target::get).toList();
        MatchedItems subset = new MatchedItems(referenceItems.size(), targetItems.size(), check);
        matchValues(referenceItems, targetItems, subset);

        for (int i = 0; i < subset.targetIndices.length; i++) {
            int targetIndex = subset.targetIndices[i];
            if (targetIndex >= 0) pairs.link(referencePositions.get(i), targetPositions.get(targetIndex));
        }
    }

    /** Возвращает исходные индексы элементов выбранной внешней формы. */
    private static List<Integer> positions(List<Node> nodes, Predicate<Node> include) {
        return IntStream.range(0, nodes.size()).filter(index -> include.test(nodes.get(index))).boxed().toList();
    }

    /** Индексирует коллекции по содержимому независимо от вложенных перестановок. */
    private Map<Integer, Integer> uniqueContents(List<Node> items) {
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
    private void matchPlaceholders(List<Node> target, MatchedItems pairs) {
        if (target.stream().noneMatch(this::isPlaceholder)) return;
        pairs.matchGaps((i, j, single) -> isPlaceholder(target.get(j)));
        // В режиме порядка цели добавления могли попасть в конец. Число свободных мест должно совпадать.
        if (target.size() != pairs.targetIndices.length) return;
        for (int j = pairs.nextFree(0); j < target.size(); j = pairs.nextFree(j + 1)) {
            check.run();
            if (!isPlaceholder(target.get(j))) return;
        }
        int next = 0;
        for (int i = 0; i < pairs.targetIndices.length; i++) {
            if (pairs.targetIndices[i] >= 0) continue;
            next = pairs.nextFree(next);
            pairs.link(i, next);
        }
    }

    /** {@return является ли значение строковой заглушкой, записываемой при выборе PLACEHOLDER} */
    private boolean isPlaceholder(Node node) {
        return Tag.STR.getValue().equals(node.tag)
                && (placeholder.equals(node.value) || Choice.PLACEHOLDER_TEXT.equals(node.value));
    }
}
