package dev.configpassage.core.yaml;

import java.util.ArrayList;
import java.util.List;

/**
 * Находит однострочные подстановки в двойных фигурных скобках. Внутренний язык шаблона не выполняется.
 * Парсер и редактор используют одни границы, включая кавычки и скобки в аргументах функций.
 */
public final class YamlTemplates {
    /** Границы выражения вместе со скобками в координатах UTF-16. Правая граница не включена. */
    public record Span(int start, int end) {}

    /** У класса нет состояния. Каждый поиск относится к одному документу или скаляру. */
    private YamlTemplates() {}

    /** Возвращает закрытые выражения по порядку. Незавершённый ввод не поглощает следующую строку. */
    public static List<Span> find(String text) {
        int start = text.indexOf("{{");
        if (start < 0) return List.of();

        List<Span> spans = new ArrayList<>();
        while (start >= 0) {
            int end = closingOffset(text, start + 2);
            if (end < 0) {
                int nextLine = text.indexOf('\n', start);
                if (nextLine < 0) break;
                start = text.indexOf("{{", nextLine + 1);
            } else {
                spans.add(new Span(start, end));
                start = text.indexOf("{{", end);
            }
        }
        return spans;
    }

    /** Пропускает скобки в аргументах. Для произвольного текста без парной кавычки достаточно закрывающей пары. */
    private static int closingOffset(String text, int from) {
        char quote = 0;
        int depth = 0;
        int fallback = -1;
        for (int i = from; i < text.length(); i++) {
            char current = text.charAt(i);
            if (current == '\n' || current == '\r') break;
            if (current == '}' && text.startsWith("}}", i) && fallback < 0) fallback = i + 2;
            if (quote != 0) {
                if (current == '\\' && i + 1 < text.length() && text.charAt(i + 1) != '\n') i++;
                else if (current == quote) quote = 0;
            } else if (current == '"' || current == '\'' || current == '`') quote = current;
            else if (current == '{') depth++;
            else if (current == '}' && depth > 0) depth--;
            else if (current == '}' && text.startsWith("}}", i)) return i + 2;
        }
        return fallback;
    }
}
