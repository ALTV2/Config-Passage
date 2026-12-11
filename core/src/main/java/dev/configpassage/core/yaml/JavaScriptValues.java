package dev.configpassage.core.yaml;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.io.JsonStringEncoder;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.snakeyaml.engine.v2.nodes.Tag;

/**
 * Преобразует статические объекты и массивы JavaScript в узлы ядра без исполнения скрипта.
 * Диапазоны исходного текста позволяют сохранить имена полей, комментарии и точную запись чисел.
 * Узлы из другого документа не получают доступ к этим диапазонам даже при совпадении значений.
 */
public final class JavaScriptValues {
    private static final int MAX_DEPTH = 256;
    private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_$][a-zA-Z0-9_$]*");
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[Ee][+-]?[0-9]+)?");
    private static final JsonFactory JSON = JsonFactory.builder()
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS, JsonReadFeature.ALLOW_SINGLE_QUOTES,
                    JsonReadFeature.ALLOW_UNQUOTED_FIELD_NAMES, JsonReadFeature.ALLOW_TRAILING_COMMA)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_DEPTH).build())
            .build();

    private static final Pattern COMMENT = Pattern.compile("//[^\\r\\n]*|/\\*(?s:.*?)\\*/");
    private final String source;
    private final Set<Node> originals = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Node, String> labels = new IdentityHashMap<>();
    private final Map<Node, String> before = new IdentityHashMap<>(), after = new IdentityHashMap<>();
    private final Node root;

    /**
     * Разбирает первое значение, оставляя проверку окончания скрипта вызывающему коду.
     * @param source текст с начала объекта или массива, без объявления переменной
     * @param check проверка отмены перед чтением каждого узла
     * @return разобранное значение и позиции фрагментов в исходной строке
     * @throws IOException если встретилось выражение, недопустимый ключ или повтор поля
     */
    public static JavaScriptValues read(String source, Runnable check) throws IOException {
        try (JsonParser parser = JSON.createParser(source)) {
            parser.nextToken();
            return new JavaScriptValues(source, parser, check);
        }
    }

    /** Индекс исходного текста принадлежит только этому документу и не смешивается со смещениями YAML. */
    private JavaScriptValues(String source, JsonParser parser, Runnable check) throws IOException {
        this.source = source;
        root = readNode(parser, check);
    }

    /** {@return корень сравниваемых данных} */
    public Node root() {
        return root;
    }

    /** {@return смещение сразу за закрывающей скобкой, в символах UTF-16} */
    public int length() {
        return root.end;
    }

    /** Сохраняет типы, точную запись числа и диапазон для повторного использования неизменённых поддеревьев. */
    private Node readNode(JsonParser parser, Runnable check) throws IOException {
        check.run();
        int start = (int) parser.currentTokenLocation().getCharOffset();
        int line = parser.currentTokenLocation().getLineNr();
        Node node = switch (parser.currentToken()) {
            case START_ARRAY, START_OBJECT -> collection(parser, line, check);
            case VALUE_STRING -> Node.string(parser.getText());
            case VALUE_NUMBER_INT -> new Node(Kind.SCALAR, Tag.INT.getValue(), parser.getText(), line);
            case VALUE_NUMBER_FLOAT -> new Node(Kind.SCALAR, Tag.FLOAT.getValue(), parser.getText(), line);
            case VALUE_TRUE, VALUE_FALSE -> new Node(Kind.SCALAR, Tag.BOOL.getValue(), parser.getText(), line);
            case VALUE_NULL -> new Node(Kind.SCALAR, Tag.NULL.getValue(), "null", line);
            default -> throw new IOException("Ожидалось статическое значение JavaScript");
        };
        originals.add(node);
        node.start = start;
        node.end = (int) parser.currentLocation().getCharOffset();
        return node;
    }

    /** Сохраняет порядок элементов и привязывает комментарии перед полем к его ключу. */
    private Node collection(JsonParser parser, int line, Runnable check) throws IOException {
        boolean object = parser.currentToken() == JsonToken.START_OBJECT;
        Node result = object ? new Node(Kind.MAP, Tag.MAP.getValue(), "", line)
                : new Node(Kind.LIST, Tag.SEQ.getValue(), "", line);
        List<Node> children = new ArrayList<>();
        int cursor = (int) parser.currentLocation().getCharOffset();
        Node previous = null;

        while (!parser.nextToken().isStructEnd()) {
            int start = (int) parser.currentTokenLocation().getCharOffset();
            Node member = readMember(parser, children, start, check);
            comments(cursor, start, previous, member);
            previous = member;
            cursor = children.getLast().end;
        }
        comments(cursor, (int) parser.currentTokenLocation().getCharOffset(), previous, null);
        result.children = List.copyOf(children);
        return result;
    }

    /** У объекта сохраняет исходное написание ключа вплоть до начала значения. У массива возвращает сам элемент. */
    private Node readMember(JsonParser parser, List<Node> children, int start, Runnable check) throws IOException {
        Node key = null;
        if (parser.currentToken() == JsonToken.FIELD_NAME) {
            key = key(parser.currentName(), source.charAt(start));
            children.add(key);
            parser.nextToken();
        }
        Node value = readNode(parser, check);
        children.add(value);
        if (key == null) return value;
        labels.put(key, source.substring(start, value.start));
        return key;
    }

    /** Однострочный комментарий после значения относится к этому полю, отдельная строка — к следующему. */
    private void comments(int start, int end, Node previous, Node next) {
        Matcher comment = COMMENT.matcher(source).region(start, end);
        while (comment.find()) {
            boolean inline = previous != null && (next == null || source.substring(start, comment.start()).indexOf('\n') < 0);
            if (inline) after.merge(previous, comment.group(), (left, right) -> left + "\n" + right);
            else if (next != null) before.merge(next, comment.group(), (left, right) -> left + "\n" + right);
        }
    }

    /** Jackson разрешает в ключах без кавычек больше символов, чем JS. __proto__ имеет особую семантику. */
    private static Node key(String name, char first) throws IOException {
        if (name.equals("__proto__") || first != '"' && first != '\'' && !IDENTIFIER.matcher(name).matches())
            throw new IOException("Неподдерживаемый ключ JavaScript");
        return Node.string(name);
    }

    /** Проверяет результат повторным разбором без исполнения кода. Неизменившиеся поддеревья цели берёт прямо из исходной строки. */
    public String render(Node value, Runnable check) {
        StringBuilder text = new StringBuilder();
        append(text, value, 0, check);
        String body = text.toString();
        try {
            if (read(body, check).length() == body.length()) return body;
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Значение не удалось записать в JavaScript", invalid);
        }
        throw new IllegalArgumentException("После значения JavaScript остался лишний текст");
    }

    /** Печатает новый или изменённый фрагмент, контролируя глубину также для ручного ввода. */
    private void append(StringBuilder text, Node value, int depth, Runnable check) {
        check.run();
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("Слишком глубокая вложенность JavaScript");
        if (originals.contains(value)) text.append(source, value.start, value.end);
        else if (value.kind == Kind.SCALAR) text.append(scalar(value));
        else appendCollection(text, value, depth, check);
    }

    /** Для изменённой коллекции восстанавливает комментарии и разделители, сохраняя исходные дочерние значения. */
    private void appendCollection(StringBuilder text, Node value, int depth, Runnable check) {
        boolean object = value.kind == Kind.MAP;
        text.append(object ? '{' : '[');
        List<Node> children = value.children();
        String indent = "  ".repeat(depth + 1);
        for (int i = 0; i < children.size();) {
            Node first = children.get(i++);
            text.append('\n').append(indent);
            if (before.containsKey(first)) text.append(before.get(first)).append('\n').append(indent);
            if (object) text.append(labels.containsKey(first) ? labels.get(first) : fieldName(first.value) + ": ");
            append(text, object ? children.get(i++) : first, depth + 1, check);
            if (i < children.size()) text.append(',');
            if (after.containsKey(first)) text.append(' ').append(after.get(first));
        }
        if (!children.isEmpty()) text.append('\n').append("  ".repeat(depth));
        text.append(object ? '}' : ']');
    }

    /** Преобразует типизированное значение YAML в допустимый литерал JavaScript, в том числе при ручном вводе. */
    private static String scalar(Node node) {
        if (Tag.STR.getValue().equals(node.tag)) return quote(node.value);
        if (Tag.NULL.getValue().equals(node.tag)) return "null";
        if (Tag.BOOL.getValue().equals(node.tag)) return Boolean.toString(Boolean.parseBoolean(node.value));
        if (NUMBER.matcher(node.value).matches()) return node.value;
        Object number = YamlScalars.normalized(node);
        if (number instanceof String) throw new IllegalArgumentException("Для JavaScript укажите конечное число");
        return number.toString();
    }

    /** Ключи со знаками препинания заключает в кавычки. Метасвойство запрещено и в ручном значении. */
    private static String fieldName(String name) {
        if (name.equals("__proto__")) throw new IllegalArgumentException("Ключ __proto__ не поддерживается в JavaScript");
        return IDENTIFIER.matcher(name).matches() ? name : quote(name);
    }

    /** Экранирует управляющие символы, кавычки и разделители строк JavaScript. */
    private static String quote(String text) {
        String encoded = new String(JsonStringEncoder.getInstance().quoteAsString(text));
        return "\"" + encoded.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029") + "\"";
    }
}
