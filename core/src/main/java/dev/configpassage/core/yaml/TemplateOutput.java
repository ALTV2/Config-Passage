package dev.configpassage.core.yaml;

import dev.configpassage.core.yaml.YamlTemplates.Span;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Сохраняет написание выражений при печати, даже если итоговое дерево собрано из нескольких контуров. */
final class TemplateOutput {
    private final List<String> expressions = new ArrayList<>();
    private String marker;
    private Pattern tokens;

    /** На печати связывает выражения с уникальными номерами, чтобы эмиттер сохранил исходный стиль кавычек. */
    String protect(String text) {
        List<Span> spans = YamlTemplates.find(text);
        if (spans.isEmpty()) return text;
        if (marker == null) {
            marker = "cp" + UUID.randomUUID();
            tokens = Pattern.compile(marker + "([0-9]+)_");
        }
        StringBuilder result = new StringBuilder(text.length());
        int previous = 0;
        for (Span span : spans) {
            result.append(text, previous, span.start()).append(marker).append(expressions.size()).append('_');
            expressions.add(text.substring(span.start(), span.end()));
            previous = span.end();
        }
        return result.append(text, previous, text.length()).toString();
    }

    /** Доллары и обратные косые черты в выражениях остаются буквальными при подстановке в результат. */
    String restore(String yaml) {
        if (marker == null) return yaml;
        return tokens.matcher(yaml).replaceAll(match ->
                Matcher.quoteReplacement(expressions.get(Integer.parseInt(match.group(1)))));
    }
}
