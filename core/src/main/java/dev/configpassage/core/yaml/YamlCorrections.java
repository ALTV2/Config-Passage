package dev.configpassage.core.yaml;

import dev.configpassage.core.yaml.YamlDocument.Node;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.snakeyaml.engine.v2.scanner.StreamReader;

/**
 * Восстанавливает то, что SnakeYAML не может напечатать напрямую. Индекс в порядке обхода
 * связывает исходное значение с его положением в тексте после выбора отступов эмиттером.
 */
final class YamlCorrections {
    private static final String INDENT_SAMPLE = " x";
    private final Map<Integer, String> bodies = new HashMap<>();
    private final Map<Integer, String> comments = new HashMap<>();

    /** Откладывает комментарий корня или значения явного ключа до появления координат. */
    void comment(int index, String text) { comments.put(index, text); }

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

    /**
     * Один раз разбирает напечатанный YAML и вносит правки с конца. Если у литерала есть
     * комментарий, сначала меняет тело, чтобы вставка в заголовок не сдвинула его начало.
     */
    String restore(String yaml, Runnable check) {
        if (bodies.isEmpty() && comments.isEmpty()) return yaml;
        List<Node> nodes = YamlTree.nodes(YamlDocument.parse(yaml, check).root);
        StringBuilder output = new StringBuilder(yaml);

        for (int i = nodes.size() - 1; i >= 0; i--) {
            check.run();
            Node node = nodes.get(i);
            String body = bodies.get(i), comment = comments.get(i);
            if (body != null) replaceBody(yaml, output, node.start, body);
            if (comment != null) {
                int end = node.blockScalar() ? YamlLayout.lineEnd(yaml, node.start) : node.end;
                output.insert(end, " #" + comment);
            }
        }
        return output.toString();
    }

    /** Берёт отступ из строки-образца и применяет его к каждой строке исходного литерала. */
    private static void replaceBody(String yaml, StringBuilder output, int header, String body) {
        int start = YamlLayout.lineEnd(yaml, header) + 1;
        int end = YamlLayout.lineEnd(yaml, start);
        String indent = yaml.substring(start, end - INDENT_SAMPLE.length());
        output.replace(start, end, body.isEmpty() ? "" : indent + body.replace("\n", "\n" + indent));
    }
}
