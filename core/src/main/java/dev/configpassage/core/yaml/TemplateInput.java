package dev.configpassage.core.yaml;

import dev.configpassage.core.yaml.YamlTemplates.Span;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.snakeyaml.engine.v2.events.ScalarEvent;

/** Подставляет во входной поток SnakeYAML нейтральные значения и восстанавливает шаблоны при чтении событий. */
final class TemplateInput {
    private final String source;
    private final String marker;
    private final Pattern tokens;
    final String masked;

    /** Сохраняет ширину каждого выражения в UTF-16. При отсутствии шаблонов использует исходную строку. */
    TemplateInput(String source) {
        this.source = source;
        List<Span> spans = YamlTemplates.find(source);
        if (spans.isEmpty()) {
            masked = source;
            marker = null;
            tokens = null;
            return;
        }

        marker = unusedMarker();
        tokens = Pattern.compile(marker + "x+" + marker);
        StringBuilder result = new StringBuilder(source);
        for (Span span : spans) {
            String padding = "x".repeat(span.end() - span.start() - 2);
            result.replace(span.start(), span.end(), marker + padding + marker);
        }
        masked = result.toString();
    }

    /** Не допускает совпадения маркера с текстом документа или экранированным символом в кавычках. */
    private String unusedMarker() {
        String lower = source.toLowerCase(Locale.ROOT);
        for (char candidate = '\uE000'; candidate <= '\uF8FF'; candidate++) {
            String hex = Integer.toHexString(candidate);
            if (source.indexOf(candidate) < 0 && !lower.contains("\\u" + hex) && !lower.contains("\\u0000" + hex))
                return String.valueOf(candidate);
        }
        throw new IllegalArgumentException("Нет свободного разделителя шаблонов YAML");
    }

    /** Пропускает заголовок блочного скаляра. Комментарий после знака | может содержать собственный шаблон. */
    String scalar(ScalarEvent event, int start) {
        if (marker == null) return event.getValue();
        int body = switch (event.getScalarStyle()) {
            case LITERAL, FOLDED -> YamlLayout.lineEnd(masked, start) + 1;
            default -> start;
        };
        return read(event.getValue(), body);
    }

    /**
     * Возвращает исходный фрагмент по позиции в документе. Смещение внутри разобранного значения
     * может отличаться от исходного из-за кавычек, экранирования и снятых отступов литерала.
     */
    String read(String value, int start) {
        if (marker == null || !value.contains(marker)) return value;
        Matcher matches = tokens.matcher(value);
        StringBuilder result = new StringBuilder();
        while (matches.find()) {
            int begin = masked.indexOf(marker, start);
            start = begin + matches.end() - matches.start();
            matches.appendReplacement(result, Matcher.quoteReplacement(source.substring(begin, start)));
        }
        return matches.appendTail(result).toString();
    }
}
