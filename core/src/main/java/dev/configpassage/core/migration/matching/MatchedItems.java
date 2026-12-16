package dev.configpassage.core.migration.matching;

import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Однозначные соответствия внутри одной пары списков. Индекс эталона указывает на исходный
 * индекс цели. Ещё не найденный элемент отмечен числом −1, занятые позиции цели — битовой картой.
 */
final class MatchedItems {
    final int[] targetIndices;
    private final BitSet matchedTargets = new BitSet();
    private final int targetSize;
    private final Runnable check;

    /** В начале все позиции свободны, в том числе у списков разной длины. */
    MatchedItems(int referenceSize, int targetSize, Runnable check) {
        this.targetSize = targetSize;
        this.check = check;
        targetIndices = new int[referenceSize];
        Arrays.fill(targetIndices, -1);
    }

    /** {@return закончились ли свободные элементы хотя бы с одной стороны до поиска по позициям} */
    boolean complete() {
        return matchedTargets.cardinality() == Math.min(targetIndices.length, targetSize);
    }

    /** {@return следующая свободная позиция цели начиная с указанной или индекс за её концом} */
    int nextFree(int from) { return matchedTargets.nextClearBit(from); }

    /** Связывает равные типизированные значения в порядке вхождения, сохраняя число повторов. */
    void matchEqual(List<Node> reference, List<Node> target, YamlKeys keys) {
        Map<Integer, Deque<Integer>> positions = new HashMap<>();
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

    /**
     * Сдвинутый повтор можно оставить на месте, только если сохраняются все точные пары
     * и каждый промежуток допускает обычное сопоставление по позиции. Так в паре [80, 80]
     * и [8080, 80] вторая позиция не вытесняет локальный порт 8080. Пары по id не сдвигаем.
     */
    boolean canKeepOrder(List<Node> reference, List<Node> target, YamlKeys keys, PositionMatch position) {
        if (reference.size() != target.size() || complete()) return false;
        BitSet differences = new BitSet();
        int shifted = 0, stationary = 0;

        for (int i = 0; i < target.size(); i++) {
            check.run();
            int match = targetIndices[i];
            if (match == i) continue;
            int id = keys.id(reference.get(i));
            if (match >= 0 && id != keys.id(target.get(match))) return false;
            if (match >= 0) shifted++;
            if (id == keys.id(target.get(i))) stationary++;
            else differences.set(i);
        }

        return shifted > 0 && shifted == stationary && differences.stream().allMatch(i ->
                position.accepts(i, i, (i == 0 || !differences.get(i - 1)) && !differences.get(i + 1)));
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

    /** Решает, однозначна ли пара на одинаковом смещении между уже закреплёнными соседями. */
    interface PositionMatch {
        /** Проверяет пару индексов между совпавшими соседями. Флаг single означает один элемент с каждой стороны. */
        boolean accepts(int source, int target, boolean single);
    }

    /** Сравнивает позиции только между соседями, встречающимися в том же порядке в обоих списках. */
    void matchGaps(PositionMatch position) {
        matchedTargets.set(targetSize); // Правая граница последнего участка.
        int sourceStart = 0, targetStart = 0;

        for (int i = 0; i <= targetIndices.length; i++) {
            check.run();
            int end = i == targetIndices.length ? targetSize : targetIndices[i];
            if (end < 0) continue;
            if (i > sourceStart && matchedTargets.nextSetBit(targetStart) == end) {
                matchRange(sourceStart, i, targetStart, end, position);
            }
            sourceStart = i + 1;
            targetStart = end + 1;
        }
    }

    /** Пробует только общую часть промежутка, не сдвигая соседей из-за добавления или удаления. */
    private void matchRange(int source, int sourceEnd, int target, int targetEnd, PositionMatch position) {
        boolean single = sourceEnd - source == 1 && targetEnd - target == 1;
        while (source < sourceEnd && target < targetEnd) {
            if (position.accepts(source, target, single)) link(source, target);
            source++;
            target++;
        }
    }
}
