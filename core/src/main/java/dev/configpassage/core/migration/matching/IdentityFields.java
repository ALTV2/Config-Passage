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
        int priority() { return (parentPath == 0 ? 0 : 2) + (identifier() ? 0 : 1); }

        /** {@return служит ли поле явным идентификатором объекта} */
        boolean identifier() { return name.equals("id") || name.equals("uuid"); }
    }

    /** Идентификаторы значений поля или пары method и path. Для простого поля pathId равен −1. */
    record Signal(Field field, int valueId, int pathId) {}

    /** Отображение вместе с номером его пути для обхода без рекурсии. */
    private record Mapping(int path, Node node) {}

    private final Map<Field, Integer> paths = new HashMap<>();
    private final YamlKeys keys;
    private final Runnable check;

    /** Общая нумерация путей нужна только в пределах двух сравниваемых списков. */
    IdentityFields(YamlKeys keys, Runnable check) {
        this.keys = keys;
        this.check = check;
    }

    /** Собирает признаки из отображений. Вложенный список образует собственную область идентичности. */
    Map<Field, Signal> collect(Node root) {
        if (root.kind != Kind.MAP) return Map.of();
        Map<Field, Signal> result = new HashMap<>();
        Deque<Mapping> pending = new ArrayDeque<>(List.of(new Mapping(0, root)));

        while (!pending.isEmpty()) scan(pending.pop(), result, pending);
        return result;
    }

    /**
     * За один проход по парам ключей и значений находит простые признаки и маршрут method + path.
     * Ключи уже проверены парсером. Строить ещё одну карту всех полей для каждого объекта не нужно.
     */
    private void scan(Mapping object, Map<Field, Signal> result, Deque<Mapping> pending) {
        List<Node> children = object.node.children();
        Node method = null, path = null;
        for (int i = 0; i < children.size(); i += 2) {
            check.run();
            String name = children.get(i).value;
            Node value = children.get(i + 1);
            if (value.kind == Kind.MAP) {
                int child = paths.computeIfAbsent(new Field(object.path, name), ignored -> paths.size() + 1);
                pending.push(new Mapping(child, value));
            } else if (usable(value)) {
                if (name.equals("method")) method = value;
                else if (name.equals("path")) path = value;
                else if (NAMES.contains(name)) add(result, new Field(object.path, name), value, null);
            }
        }
        if (method != null && path != null) add(result, new Field(object.path, "method+path"), method, path);
    }

    /** У составного признака учитывает обе части с их YAML-типами. */
    private void add(Map<Field, Signal> result, Field field, Node value, Node path) {
        result.put(field, new Signal(field, keys.id(value), path == null ? -1 : keys.id(path)));
    }

    /** {@return можно ли использовать значение поля для идентификации или подписи объекта} */
    public static boolean usable(Node node) {
        return node.kind == Kind.SCALAR && !node.value.isBlank() && !Tag.NULL.getValue().equals(node.tag);
    }
}
