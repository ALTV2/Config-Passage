package dev.configpassage.core.migration.matching;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.migration.matching.IdentityFields.Field;
import dev.configpassage.core.migration.matching.IdentityFields.Signal;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

/** Связывает объекты одного списка по уникальным опознавательным полям и маршрутам. */
final class ObjectIdentity {
    /** Индекс подходящего элемента и приоритет совпадения. При отсутствии однозначной пары индекс равен −1. */
    private record Candidate(int index, int priority) {}

    private final List<Map<Field, Signal>> signalsByItem = new ArrayList<>();
    private final Map<Signal, Integer> ownerIndices = new HashMap<>();
    private final Map<Integer, Node> unidentifiedMaps = new LinkedHashMap<>();

    /** Индексирует вхождения, сохраняя повторы как неоднозначный индекс −1. */
    private ObjectIdentity(List<Node> nodes, Map<Field, Integer> paths, YamlKeys keys, Runnable check) {
        for (int i = 0; i < nodes.size(); i++) {
            check.run();
            Node node = nodes.get(i);
            Map<Field, Signal> signals = IdentityFields.collect(node, paths, keys, check);
            signalsByItem.add(signals);
            for (Signal signal : signals.values()) ownerIndices.merge(signal, i, (a, b) -> -1);
            if (node.kind == Kind.MAP && signals.isEmpty()) unidentifiedMaps.put(i, node);
        }
    }

    /** Выбирает лучший однозначный индекс другой стороны. Спор двух признаков одного ранга оставляет выбор открытым. */
    private Candidate candidate(int index, ObjectIdentity other) {
        int bestPriority = Integer.MAX_VALUE, bestIndex = -1;

        for (Signal signal : signalsByItem.get(index).values()) {
            if (ownerIndices.get(signal) != index) continue;
            int target = other.ownerIndices.getOrDefault(signal, -1);
            if (target < 0) continue;
            int priority = signal.field().priority();
            if (priority < bestPriority) {
                bestPriority = priority;
                bestIndex = target;
            } else if (priority == bestPriority && bestIndex != target) bestIndex = -1;
        }

        return new Candidate(bestIndex, bestPriority);
    }

    /** Различие более сильного уникального ключа исключает пару. Для id и uuid это верно и при равном ранге. */
    private boolean compatible(int index, ObjectIdentity other, Candidate candidate) {
        Map<Field, Signal> destination = other.signalsByItem.get(candidate.index);

        for (Signal left : signalsByItem.get(index).values()) {
            Field field = left.field();
            boolean stronger = field.priority() < candidate.priority;
            boolean sameIdRank = field.identifier() && field.priority() == candidate.priority;
            if ((!stronger && !sameIdRank) || ownerIndices.get(left) != index) continue;
            Signal right = destination.get(field);
            if (right != null && other.ownerIndices.get(right) == candidate.index && !left.equals(right)) return false;
        }

        return true;
    }

    /** Связывает взаимно однозначные пары и возвращает проверку отсутствия признаков у обоих элементов. */
    static BiPredicate<Integer, Integer> match(List<Node> reference, List<Node> target, YamlKeys keys,
                                                SequenceAlignment pairs, Runnable check) {
        Map<Field, Integer> paths = new HashMap<>();
        ObjectIdentity left = new ObjectIdentity(reference, paths, keys, check);
        ObjectIdentity right = new ObjectIdentity(target, paths, keys, check);
        Candidate[] reverseCandidates = new Candidate[target.size()];

        for (int i = 0; i < reference.size(); i++) {
            check.run();
            if (pairs.targetIndices[i] >= 0) continue;
            Candidate candidate = left.candidate(i, right);
            int targetIndex = candidate.index;
            if (!pairs.available(i, targetIndex) || !left.compatible(i, right, candidate)) continue;
            if (reverseCandidates[targetIndex] == null) reverseCandidates[targetIndex] = right.candidate(targetIndex, left);
            if (reverseCandidates[targetIndex].index == i) pairs.link(i, targetIndex);
        }
        AnonymousObjects.match(left.unidentifiedMaps, right.unidentifiedMaps, keys, pairs, check);
        return (i, j) -> left.signalsByItem.get(i).isEmpty() && right.signalsByItem.get(j).isEmpty();
    }
}
