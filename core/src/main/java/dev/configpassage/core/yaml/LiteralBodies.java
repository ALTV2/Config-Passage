package dev.configpassage.core.yaml;

import dev.configpassage.core.yaml.YamlDocument.Node;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import org.snakeyaml.engine.v2.scanner.StreamReader;

/** Сохраняет стиль | там, где SnakeYAML предпочитает кавычки из-за табуляции, пустой строки или пробелов. */
final class LiteralBodies {
    private static final String INDENT_SAMPLE = " x";
    private final NavigableMap<Integer, String> bodies = new TreeMap<>();

    /** Эмиттер определяет отступ и индикатор конца строки на образце с тем же количеством завершающих LF. */
    Node prepare(Node node, int nodeIndex) {
        String text = node.value;
        if (!node.isLiteralString() || !needsTemplate(text)) return node;
        int end = text.length();

        while (end > 0 && text.charAt(end - 1) == '\n') end--;
        bodies.put(nodeIndex, text.substring(0, end));
        return Node.literal(INDENT_SAMPLE + text.substring(end));
    }

    /** Использует образец отступа, только если YAML может сохранить текст в блочном стиле. */
    private static boolean needsTemplate(String text) {
        boolean mayNeedQuotes = text.isEmpty() || text.contains("\t") || text.endsWith(" ") || text.contains(" \n");
        return mayNeedQuotes && !text.contains("\r") && !text.contains("\u0085") && StreamReader.isPrintable(text);
    }

    /** Находит строки образцов по координатам YAML и подставляет тела с известным отступом. */
    String restore(String yaml, Runnable check) {
        if (bodies.isEmpty()) return yaml;
        List<Node> nodes = YamlTree.nodes(YamlDocument.parse(yaml, check).root);
        StringBuilder output = new StringBuilder(yaml);

        for (Map.Entry<Integer, String> entry : bodies.descendingMap().entrySet()) {
            int header = nodes.get(entry.getKey()).start;
            int start = YamlLayout.lineEnd(yaml, header) + 1;
            int end = YamlLayout.lineEnd(yaml, start);
            String indent = yaml.substring(start, end - INDENT_SAMPLE.length());
            String body = entry.getValue().replace("\n", "\n" + indent);
            output.replace(start, end, body.isEmpty() ? "" : indent + body);
        }

        return output.toString();
    }
}
