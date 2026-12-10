package dev.configpassage.core.migration.matching;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlKeys;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.snakeyaml.engine.v2.nodes.Tag;

/** Выделяет типизированные признаки идентичности, сохраняя путь каждого поля. */
public final class IdentityFields {
    /** Имена полей для сопоставления и подписи элемента списка. */
    public static final List<String> NAMES = List.of("id", "uuid", "name", "key", "code");
    /** Одинаковый номер родителя обозначает один и тот же путь ключей в обоих документах. */
    record Field(int parentPath, String name) {
        /** {@return приоритет пути. Поля самого объекта старше вложенных, на одном уровне первыми идут id и uuid} */
        int priority() {
            return (parentPath == 0 ? 0 : 2) + (identifier() ? 0 : 1);
        }

        /** {@return служит ли поле явным идентификатором объекта} */
        boolean identifier() {
            return name.equals("id") || name.equals("uuid");
        }
    }

    /** Идентификаторы значений поля или пары method и path. Для простого поля pathId равен −1. */
    record Signal(Field field, int valueId, int pathId) {}

    /** Отображение и его путь для обхода вложений без рекурсии по Java-стеку. */
    private record Mapping(int path, Node node) {}

    /** Собирает признаки из отображений. Вложенный список образует собственную область идентичности. */
    static Map<Field, Signal> collect(Node root, Map<Field, Integer> paths, YamlKeys keys, Runnable check) {
        if (root.kind != Kind.MAP) return Map.of();
        Map<Field, Signal> result = new HashMap<>();
        Deque<Mapping> pending = new ArrayDeque<>(List.of(new Mapping(0, root)));

        while (!pending.isEmpty()) {
            check.run();
            Mapping current = pending.pop();
            Map<String, YamlKeys.Entry> entries = YamlKeys.entries(current.node);
            for (YamlKeys.Entry entry : entries.values()) {
                check.run();
                Field field = new Field(current.path, entry.key().value);
                Node value = entry.value();
                if (value.kind == Kind.MAP) {
                    int path = paths.computeIfAbsent(field, k -> paths.size() + 1);
                    pending.push(new Mapping(path, value));
                } else if (NAMES.contains(field.name) && usable(value)) {
                    result.put(field, new Signal(field, keys.id(value), -1));
                }
            }
            addRoute(result, new Field(current.path, "method+path"), entries, keys);
        }

        return result;
    }

    /** Сохраняет маршрут только при наличии скалярного метода и пути. */
    private static void addRoute(Map<Field, Signal> result, Field route, Map<String, YamlKeys.Entry> fields, YamlKeys keys) {
        YamlKeys.Entry method = fields.get("method");
        YamlKeys.Entry path = fields.get("path");
        if (method != null && path != null && usable(method.value()) && usable(path.value()))
            result.put(route, new Signal(route, keys.id(method.value()), keys.id(path.value())));
    }

    /** {@return можно ли использовать значение поля для идентификации или подписи объекта} */
    public static boolean usable(Node node) {
        return node.kind == Kind.SCALAR && !node.value.isBlank() && !Tag.NULL.getValue().equals(node.tag);
    }

    /** Служебные методы работают с узлами переданного документа. */
    private IdentityFields() {}
}
