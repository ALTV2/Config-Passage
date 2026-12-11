package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Читает ячейки таблицы из исходной цели. Решения других контуров на эти значения не влияют. */
final class ExistingValues {
    private static final int LIMIT = 100;
    private static final Node NO_COMMENTS = Node.string("");

    private final NavigableSet<String> requested;
    private final Map<String, ExistingValue> values = new HashMap<>();

    /** Индекс ограничен путями, которые появились хотя бы в одном из планов добавления. */
    ExistingValues(Set<String> paths) {
        requested = new TreeSet<>(paths);
    }

    /** Возвращает исходное значение по позиции в эталоне, даже если в цели список переставлен. */
    ExistingValue get(String referencePath) {
        return values.get(referencePath);
    }

    /** {@return краткие подписи исходных значений в координатах эталона} */
    Map<String, String> summaries() {
        return values.values().stream().collect(Collectors.toUnmodifiableMap(ExistingValue::path, ExistingValue::summary));
    }

    /** Сохраняет только реальные значения. Контур с отсутствующей веткой не получает фиктивных полей. */
    void collect(ComparedNode node, Runnable check) {
        if (requested.isEmpty() || node.target == null || node.reference == null || node.isEmbeddedRoot()) return;
        String path = pathOf(node);
        if (requested.contains(path)) values.put(path, new ExistingValue(node, path, compact(node.target, check)));
    }

    /** Раскрывает совпадающий литерал только ради видимых вложенных параметров, сохраняя исходную обёртку. */
    boolean needsContents(ComparedNode node) {
        return !requested.isEmpty() && node.target != null && node.target.isLiteralString()
                && node.reference != null && node.reference.isLiteralString()
                && node.reference.value.equals(node.target.value) && hasChildren(pathOf(node));
    }

    /** Дорогой пересчёт координат необходим только для путей, содержащих индексы списков. */
    private static String pathOf(ComparedNode node) {
        return node.path.indexOf('[') < 0 ? node.path : node.referencePath();
    }

    /** Проверяет границы сегментов, чтобы имя «api» не совпадало с началом имени «apiKey». */
    private boolean hasChildren(String path) {
        return hasPrefix(path + ".") || hasPrefix(path + "[");
    }

    /** Первый путь не меньше префикса уже показывает, есть ли подходящие потомки. */
    private boolean hasPrefix(String prefix) {
        String candidate = requested.ceiling(prefix);
        return candidate != null && candidate.startsWith(prefix);
    }

    /** Выводит маленькие плоские коллекции целиком. Крупные ветки не сериализуются даже частично. */
    private static String compact(Node value, Runnable check) {
        if (value.kind == Kind.SCALAR) return scalar(value, check);
        boolean map = value.kind == Kind.MAP;
        List<Node> children = value.children();
        int size = map ? children.size() / 2 : children.size();
        if (size <= 4 && children.stream().allMatch(item -> item.kind == Kind.SCALAR && item.value.length() <= LIMIT)) {
            StringJoiner text = new StringJoiner(", ", map ? "{" : "[", map ? "}" : "]");
            for (int i = 0; i < children.size(); i += map ? 2 : 1) {
                String key = map ? scalar(children.get(i), check) + ": " : "";
                text.add(key + scalar(children.get(map ? i + 1 : i), check));
            }
            if (text.length() <= LIMIT) return text.toString();
        }
        return map ? "{…} · полей: " + size : "[…] · элементов: " + size;
    }

    /** Сохраняет тип и кавычки YAML без комментариев. Длинные строки обрезает до запуска YAML-эмиттера. */
    private static String scalar(Node value, Runnable check) {
        if (value.value.length() > LIMIT) {
            int end = Character.isHighSurrogate(value.value.charAt(LIMIT - 1)) ? LIMIT - 1 : LIMIT;
            return value.value.substring(0, end).replace('\n', ' ') + "…";
        }
        return YamlLayout.fragment(value.withFieldComments(NO_COMMENTS), check).replace('\n', ' ').stripTrailing();
    }
}
