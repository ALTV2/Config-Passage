package dev.configpassage.core.migration.matching;

import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.snakeyaml.engine.v2.nodes.Tag;

/** Ищет составной ключ в группе объектов, у которых нет явного идентификатора. */
final class AnonymousObjects {
    private final Map<Integer, Map<String, Integer>> rows = new HashMap<>();

    /** Индексирует прямые скалярные поля каждого объекта по его исходной позиции в списке. */
    private AnonymousObjects(Map<Integer, Node> nodes, YamlKeys keys, Runnable check) {
        nodes.forEach((index, node) -> {
            check.run();
            rows.put(index, scalarFields(node, keys));
        });
    }

    /** Выбирает общие скалярные поля с одинаковыми наборами значений и частотами в обеих группах.
     * Каждое из них должно различать объекты. Для пары нужны хотя бы два таких поля и уникальный кортеж. */
    static void match(Map<Integer, Node> reference, Map<Integer, Node> target, YamlKeys keys,
                      SequenceAlignment pairs, Runnable check) {
        if (reference.size() < 2 || reference.size() != target.size()) return;

        AnonymousObjects left = new AnonymousObjects(reference, keys, check);
        AnonymousObjects right = new AnonymousObjects(target, keys, check);
        List<String> fields = new ArrayList<>();

        for (String field : left.rows.values().iterator().next().keySet()) {
            Map<Integer, Integer> referenceCounts = left.frequencies(field, check);
            if (referenceCounts.size() > 1 && referenceCounts.equals(right.frequencies(field, check))) fields.add(field);
        }
        if (fields.size() >= 2) {
            pairs.matchUnique(left.uniqueRows(fields, check), right.uniqueRows(fields, check));
        }
    }

    /** Сохраняет типизированные скалярные поля объекта. Пустые значения и флаги не служат идентификаторами. */
    private static Map<String, Integer> scalarFields(Node node, YamlKeys keys) {
        Map<String, Integer> fields = new HashMap<>();
        YamlKeys.entries(node).forEach((name, entry) -> {
            Node value = entry.value();
            if (IdentityFields.usable(value) && !Tag.BOOL.getValue().equals(value.tag))
                fields.put(name, keys.id(value));
        });
        return fields;
    }

    /** Возвращает частоты значений поля. Пропуск хотя бы в одной записи исключает поле из составного ключа. */
    private Map<Integer, Integer> frequencies(String field, Runnable check) {
        Map<Integer, Integer> frequencies = new HashMap<>();

        for (Map<String, Integer> row : rows.values()) {
            check.run();
            Integer value = row.get(field);
            if (value == null) return Map.of();
            frequencies.merge(value, 1, Integer::sum);
        }

        return frequencies;
    }

    /** Индексирует полные кортежи по исходным позициям. Повторяющийся кортеж обозначается индексом −1. */
    private Map<List<Integer>, Integer> uniqueRows(List<String> fields, Runnable check) {
        Map<List<Integer>, Integer> result = new HashMap<>();
        rows.forEach((index, row) -> {
            check.run();
            List<Integer> tuple = fields.stream().map(row::get).toList();
            result.merge(tuple, index, (first, duplicate) -> -1);
        });
        return result;
    }
}
