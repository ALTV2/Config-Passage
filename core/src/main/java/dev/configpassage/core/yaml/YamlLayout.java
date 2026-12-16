package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.embedded.EmbeddedDocument;
import java.util.List;
import org.snakeyaml.engine.v2.nodes.Tag;

/**
 * Связывает дерево одного документа со смещениями в исходном тексте с переводами строк LF. Диапазон
 * {@code [replaceStart, replaceEnd)} ограничивает фрагмент, который миграция может заменить.
 */
public final class YamlLayout implements EmbeddedDocument {
    private final String text;
    public final YamlDocument doc;
    private final int replaceStart, replaceEnd;

    /** Разбирает текст один раз. При ошибке сохраняет имя контура для сообщения пользователю. */
    public YamlLayout(String location, String text, Runnable check) {
        this(text, YamlDocument.parse(location, text, check));
    }

    /**
     * Выбирает рабочий диапазон вокруг корня. Для отсутствующего корня границей вставки становится конец
     * файла с сохранением заголовочных комментариев.
     * @param text весь YAML-поток со смещениями UTF-16
     * @param doc документ, полученный при разборе этого текста
     */
    public YamlLayout(String text, YamlDocument doc) {
        this.text = text;
        this.doc = doc;
        if (doc.root == null) {
            replaceStart = replaceEnd = text.length();
        } else {
            int firstLineStart = lineStart(doc.root.start);
            replaceStart = text.substring(firstLineStart, doc.root.start).isBlank() ? firstLineStart : doc.root.start;
            replaceEnd = doc.root.start == doc.root.end ? replaceStart : lineEnd(text, Math.max(contentEnd(doc.root), doc.root.commentEnd));
        }
    }

    /** {@return смещение начала строки, содержащей указанную позицию} */
    private int lineStart(int position) { return text.lastIndexOf('\n', position - 1) + 1; }

    /**
     * {@return смещение ближайшего LF начиная с указанной позиции либо длина текста для последней строки}
     * @param text исходный YAML с переводами строк LF
     * @param position смещение в тексте от нуля
     */
    static int lineEnd(String text, int position) {
        int lf = text.indexOf('\n', position);
        return lf < 0 ? text.length() : lf;
    }

    /**
     * Вычисляет исключающую правую границу значимого текста. Для блочных коллекций
     * использует последнего потомка, у блочного скаляра отделяет завершающий LF.
     * @param last узел, конец которого нужно найти
     * @return смещение для извлечения исходного написания узла
     */
    private int contentEnd(Node last) {
        while (!last.flow && !last.children.isEmpty()) last = last.children.getLast();
        int end = last.end;
        if (last.blockScalar() && end > last.start && text.charAt(end - 1) == '\n') end--;
        return end;
    }

    /** {@return самостоятельный фрагмент для ручного ввода, с учётом кавычек и многострочных
     * значений. Отсутствующая сторона обозначается Java null} */
    public static String fragment(Node node, Runnable check) {
        return node == null ? null : render(node, check, false);
    }

    /** Печатает ключ родительского поля с двоеточием. Эмиттер сохраняет кавычки и явные сложные ключи. */
    public static String fieldHeader(Node key, Runnable check) {
        Node empty = new Node(Kind.SCALAR, Tag.NULL.getValue(), "", key.line);
        Node field = new Node(Kind.MAP, Tag.MAP.getValue(), "", key.line);
        field.children = List.of(key.withFieldComments(empty), empty);
        return render(field, check, true);
    }

    /** Печатает один элемент с ключом отображения или маркером списка. Корень показывается целиком.
     * У обёртки нет чужих комментариев. Завершающий LF сохраняет стиль и содержимое блочного скаляра. */
    public static String snippet(Node parent, Node value, int index, Runnable check) {
        if (value == null) return "";
        Node root = value;
        if (parent != null) {
            root = new Node(parent.kind, parent.tag, "", value.line);
            root.children = parent.kind == Kind.LIST ? List.of(value) : List.of(parent.children.get(2 * index), value);
        }

        return render(root, check, true) + "\n";
    }

    /** {@return корень исходного YAML-документа} */
    @Override public Node root() { return doc.root; }

    /** Записывает корень вложенного YAML с отступами и интервалами собранных узлов. */
    @Override public String replaceRoot(Node root, Runnable check) {
        return replaceRoot(root, check, false);
    }

    /** Записывает корень на место исходного, сохраняя внешние комментарии.
     * При {@code separateSections} разделяет поля верхнего уровня пустой строкой.
     * Перед возвратом проверяет типы, значения и порядок всех узлов.
     */
    public String replaceRoot(Node root, Runnable check, boolean separateSections) {
        if (root == doc.root) return text;
        String prefix = text.substring(0, replaceStart);
        String suffix = text.substring(replaceEnd);
        String result = root == null ? withoutDocumentMarkers(prefix + suffix)
                : splice(root, check, prefix, suffix, separateSections);
        if (!YamlTree.same(root, YamlDocument.parse(result, check).root))
            throw new IllegalArgumentException("После записи изменилась структура YAML");
        return result;
    }

    /** Вставляет новый корень между сохранёнными префиксом и суффиксом. У пустого документа
     * учитывает последний LF, у корня на строке открывающего маркера начинает следующую строку. */
    private String splice(Node root, Runnable check, String prefix, String suffix, boolean separateSections) {
        if (doc.root == null) {
            if (text.endsWith("\n")) suffix = "\n";
            else if (!text.isEmpty()) prefix += "\n";
        } else if (replaceStart != lineStart(doc.root.start)) prefix += "\n";
        // Литерал с |+ иначе поглотит пустые строки перед внешним комментарием или концом документа.
        Node last = root.lastLeaf();
        if (last.isLiteralString() && (last.value.equals("\n") || last.value.endsWith("\n\n")))
            suffix = suffix.replaceFirst("^\n(?:[ \t]*\n)++", "\n");
        String printed = new YamlPrinter(root, !suffix.isEmpty(), separateSections).render(check);
        return prefix + (separateSections ? printed : YamlFormatting.apply(root, printed, check)) + suffix;
    }

    /** Сохраняет комментарии при удалении корня, убирая теперь пустые маркеры документа и директивы. */
    private static String withoutDocumentMarkers(String text) {
        return text.replaceAll("(?m)^(?:---|\\.\\.\\.)(?=[ \\t]*(?:#|\\r?$))[ \\t]*", "")
                .replaceAll("(?m)^%[^\\r\\n]*(?:\\r?\\n|$)", "");
    }

    /** Печатает выбранное дерево событий SnakeYAML без внешних маркеров документа.
     * @param root итоговый корень
     * @param check проверка отмены при обходе узлов
     * @param followingLf за вставленным фрагментом уже есть LF
     * @return YAML-фрагмент с переводами строк, значимыми для конечного блочного скаляра
     */
    public static String render(Node root, Runnable check, boolean followingLf) {
        return new YamlPrinter(root, followingLf, false).render(check);
    }
}
