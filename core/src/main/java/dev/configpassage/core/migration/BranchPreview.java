package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import java.util.ArrayDeque;
import java.util.Deque;

/** Готовит две стороны локального diff по настоящим узлам YAML, включая списки и встроенные документы. */
final class BranchPreview {
    /** Выводит общие заголовки один раз и подставляет под них исходное и выбранное значения. */
    static ChangeDiff compare(ComparedNode field, Node before, Node after, Runnable check) {
        Deque<String> headers = headers(field, check);
        StringBuilder prefix = new StringBuilder();
        int indent = 0;
        for (String header : headers) {
            prefix.append(header.indent(indent));
            indent += 2;
        }

        Node parent = field.parent == null || field.isEmbeddedRoot() ? null : field.parent.reference;
        String left = YamlLayout.snippet(parent, before, field.referenceIndex, check);
        String right = YamlLayout.snippet(parent, after, field.referenceIndex, check);
        return new ChangeDiff(prefix + indent(left, indent), prefix + indent(right, indent));
    }

    /** Восстанавливает цепочку ключей и элементов списка. Корень встроенного документа добавляет знак | к полю. */
    private static Deque<String> headers(ComparedNode field, Runnable check) {
        Deque<String> headers = new ArrayDeque<>();
        boolean literal = field.isEmbeddedRoot();
        for (ComparedNode part = field.parent; part != null; part = part.parent) {
            check.run();
            if (part.isEmbeddedRoot()) {
                literal = true;
            } else if (part.parent == null) {
                if (literal) headers.push("|");
            } else {
                String label = part.key == null ? "-" : YamlLayout.fieldHeader(part.key, check);
                headers.push(literal ? label + " |" : label);
                literal = false;
            }
        }
        return headers;
    }

    /** Сдвигает фрагмент под последний заголовок. Пустые строки сохраняют содержимое литеральных значений. */
    private static String indent(String text, int width) {
        if (width == 0 || text.isEmpty()) return text;
        String spaces = " ".repeat(width);
        StringBuilder result = new StringBuilder();
        text.lines().forEach(line -> result.append(line.isEmpty() ? "" : spaces).append(line).append('\n'));
        return result.toString();
    }

    /** Вызывается только при построении предпросмотра одного выбранного пути. */
    private BranchPreview() {}
}
