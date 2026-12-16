package dev.configpassage.core.yaml;

import dev.configpassage.core.enums.Kind;
import dev.configpassage.core.yaml.YamlDocument.Node;

/**
 * Вертикальный интервал перед записью и отступ относительно её родителя. Благодаря относительным
 * координатам отступы остаются применимыми после перестановки, пропуска или вставки соседних узлов.
 */
record YamlSpacing(int blanks, int indent, boolean separateLine) {
    static final YamlSpacing NONE = new YamlSpacing(0, -1, false);

    /** Запоминает начало записи вместе с комментарием. В последовательности отсчёт идёт от дефиса. */
    static YamlSpacing read(String text, Node node, Node parent) {
        node.entryLine = node.line - 1;
        if (parent == null || parent.flow) return NONE;
        boolean item = parent.kind == Kind.LIST;
        boolean block = node.kind != Kind.SCALAR && !node.flow;
        boolean field = !item && parent.children.size() % 2 == 0;
        if (!item && !field && !block && !node.blockScalar()) return NONE;

        int line = entryStart(text, node, item ? parent.column : -1);
        boolean separate = item && block && node.entryLine < node.line - 1;
        int blanks = gap(text, line, node, parent, field || item);
        int indent = block ? node.column - parent.column : -1;
        if (node.blockScalar()) indent = bodyIndent(text, node, parent.column);
        return blanks == 0 && indent < 0 ? NONE : new YamlSpacing(blanks, indent, separate);
    }

    /** У элемента списка запись начинается с дефиса, даже если значение перенесено на следующую строку. */
    private static int entryStart(String text, Node node, int dashColumn) {
        int line = text.lastIndexOf('\n', node.start - 1) + 1;
        while (dashColumn >= 0 && line > 0 && !text.startsWith("-", line + dashColumn)) {
            line = text.lastIndexOf('\n', line - 2) + 1;
            node.entryLine--;
        }
        return line;
    }

    /** Комментарий движется вместе с записью. У |+ пустые строки входят в предыдущее значение. */
    private static int gap(String text, int line, Node node, Node parent, boolean entry) {
        if (!node.before.isEmpty()) {
            int comment = node.before.getFirst().getStartMark().orElseThrow().getLine();
            while (node.entryLine > comment && line > 0) {
                line = text.lastIndexOf('\n', line - 2) + 1;
                node.entryLine--;
            }
        }
        if (parent.children.isEmpty()) return 0;
        if (entry && YamlPrinter.keepsTrailingBreaks(parent.children.getLast().lastLeaf())) return -1;
        return !entry && node.blockScalar() ? 0 : blanksBefore(text, line);
    }

    /** Возвращает только переводы строк и отступ перед токеном многострочной коллекции в скобках. */
    static String flowBreak(String text, int end) {
        int first = end;
        for (int i = end - 1; i >= 0 && Character.isWhitespace(text.charAt(i)); i--) {
            if (text.charAt(i) == '\n') first = i;
        }
        return text.substring(first, end);
    }

    /** Считает только пустые строки между узлами, игнорируя пробелы на них. */
    private static int blanksBefore(String text, int start) {
        int count = 0;
        while (start > 0) {
            int previous = text.lastIndexOf('\n', start - 2) + 1;
            if (!text.substring(previous, start - 1).isBlank()) break;
            start = previous;
            count++;
        }
        return count;
    }

    /** {@return позиция цифры в заголовке |2-, |-2 и подобных либо -1 для неявного отступа} */
    static int indicator(String text, int start) {
        for (int i = start + 1; i < text.length() && i <= start + 2; i++) {
            char marker = text.charAt(i);
            if (marker >= '1' && marker <= '9') return i;
            if (marker != '+' && marker != '-') break;
        }
        return -1;
    }

    /** Явный индикатор отступа имеет приоритет над пробелами самого текста. */
    private static int bodyIndent(String text, Node node, int parentColumn) {
        int indicator = indicator(text, node.start);
        if (indicator >= 0) return text.charAt(indicator) - '0';
        int end = YamlLayout.lineEnd(text, node.start);
        for (int start = end + 1; start < node.end; start = end + 1) {
            end = YamlLayout.lineEnd(text, start);
            int content = start;
            while (content < end && text.charAt(content) == ' ') content++;
            if (content < end) return content - start - parentColumn;
        }
        return -1;
    }

    /** У скаляра вместо коллекции меняется только интервал перед записью, но не способ печати значения. */
    YamlSpacing following(YamlSpacing source, boolean hasComment) {
        int gap = blanks < 0 ? blanks : Math.max(source.blanks, 0);
        if (source.indent >= 0 && indent >= 0) {
            // После «- # комментарий» первый ключ обязан начинаться с новой строки.
            boolean separate = source.separateLine || hasComment && separateLine;
            return new YamlSpacing(gap, source.indent, separate);
        }
        return blanks == gap ? this : new YamlSpacing(gap, indent, separateLine);
    }
}
