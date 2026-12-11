package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import dev.configpassage.core.yaml.embedded.EmbeddedDocument;
import dev.configpassage.core.yaml.embedded.EmbeddedYaml;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeSet;

/** Читает ячейки таблицы из исходной цели. Решения других контуров на эти значения не влияют. */
final class ExistingValues {
    private static final int LIMIT = 100;
    private static final Node NO_COMMENTS = Node.string("");

    /** Позиция внутри литерала с одинаковым содержимым в эталоне и цели. */
    private record Entry(String path, Node value) {}

    private final NavigableSet<String> requested;
    private final Map<String, String> values = new HashMap<>();
    private final Runnable check;

    /** Сортировка позволяет находить запрошенные дочерние пути без перебора всех строк таблицы. */
    private ExistingValues(Set<String> paths, Runnable check) {
        requested = new TreeSet<>(paths);
        this.check = check;
    }

    /**
     * Читает данные цели по координатам эталона. Для списка это особенно важно при перестановке его элементов.
     * Корень вложенного документа пропускается, поскольку снаружи его путь принадлежит строке с литералом.
     *
     * @param nodes узлы сопоставленного дерева в порядке обхода эталона
     * @param paths поля, которые встречаются в решениях хотя бы одного контура
     * @param check прерывает обработку длинных списков и вложенных литералов
     * @return представления существующих значений для чтения, без отсутствующих полей
     */
    static Map<String, String> select(List<ComparedNode> nodes, Set<String> paths, Runnable check) {
        if (paths.isEmpty()) return Map.of();
        ExistingValues result = new ExistingValues(paths, check);
        for (ComparedNode node : nodes) {
            check.run();
            if (node.target == null || node.reference == null || node.isEmbeddedRoot()) continue;
            String path = node.path.indexOf('[') < 0 ? node.path : node.referencePath();
            result.record(path, node.target);
            if (node.reference.isLiteralString() && node.target.isLiteralString()
                    && node.reference.value.equals(node.target.value) && node.editableLeaf())
                result.readIdentical(path, node.target);
            if (result.values.size() == paths.size()) break;
        }
        return Map.copyOf(result.values);
    }

    /** Обычное сравнение пропускает идентичные литералы. Читаем их только для запрошенных вложенных полей. */
    private void readIdentical(String path, Node literal) {
        if (!hasChildren(path)) return;
        EmbeddedYaml embedded = new EmbeddedYaml();
        Deque<Entry> pending = new ArrayDeque<>(List.of(new Entry(path, literal)));

        while (!pending.isEmpty()) {
            check.run();
            Entry entry = pending.pop();
            Node value = entry.value();
            if (value != literal) record(entry.path(), value);
            if (!hasChildren(entry.path())) continue;
            if (value.isLiteralString()) {
                EmbeddedDocument document = embedded.document(value, check);
                if (document == null) continue;
                value = document.root();
            }

            enqueueChildren(entry.path(), value, pending);
        }
    }

    /** Не разворачивает соседние ветки, у которых нет запрошенного поля ни на одном уровне. */
    private void enqueueChildren(String path, Node value, Deque<Entry> pending) {
        List<Node> children = value.children();
        boolean mapping = value.kind == Kind.MAP;
        for (int i = 0; i < children.size(); i += mapping ? 2 : 1) {
            check.run();
            String segment = mapping ? ComparedNode.keySegment(children.get(i).value) : "[" + i + "]";
            String childPath = path + segment;
            if (requested.contains(childPath) || hasChildren(childPath))
                pending.push(new Entry(childPath, children.get(mapping ? i + 1 : i)));
        }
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

    /** Печатает только запрошенные значения. Отсутствие значения отличается от YAML-null. */
    private void record(String path, Node value) {
        if (requested.contains(path)) values.put(path, compact(value));
    }

    /** Выводит маленькие плоские коллекции целиком. Крупные ветки не сериализуются даже частично. */
    private String compact(Node value) {
        if (value.kind == Kind.SCALAR) return scalar(value);
        boolean map = value.kind == Kind.MAP;
        List<Node> children = value.children();
        int size = map ? children.size() / 2 : children.size();
        if (size <= 4 && children.stream().allMatch(item -> item.kind == Kind.SCALAR && item.value.length() <= LIMIT)) {
            StringJoiner text = new StringJoiner(", ", map ? "{" : "[", map ? "}" : "]");
            for (int i = 0; i < children.size(); i += map ? 2 : 1) {
                String key = map ? scalar(children.get(i)) + ": " : "";
                text.add(key + scalar(children.get(map ? i + 1 : i)));
            }
            if (text.length() <= LIMIT) return text.toString();
        }
        return map ? "{…} · полей: " + size : "[…] · элементов: " + size;
    }

    /** Сохраняет тип и кавычки YAML без комментариев. Длинные строки обрезает до запуска YAML-эмиттера. */
    private String scalar(Node value) {
        if (value.value.length() > LIMIT) {
            int end = Character.isHighSurrogate(value.value.charAt(LIMIT - 1)) ? LIMIT - 1 : LIMIT;
            return value.value.substring(0, end).replace('\n', ' ') + "…";
        }
        return YamlLayout.fragment(value.withFieldComments(NO_COMMENTS), check).replace('\n', ' ').stripTrailing();
    }
}
