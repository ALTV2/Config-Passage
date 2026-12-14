package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import dev.configpassage.core.yaml.embedded.JavaScriptConfig;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** Готовит две стороны локального diff по настоящим узлам YAML, включая списки и встроенные документы. */
final class BranchPreview {
    /** Выводит общие заголовки один раз и подставляет под них исходное и выбранное значения. */
    static ChangeDiff compare(ComparedNode field, Node before, Node after, Runnable check) {
        ComparedNode part = field;
        while (part.parent != null && !part.isEmbeddedRoot()) part = part.parent;
        if (part.isEmbeddedRoot() && part.parent.script() != null) {
            JavaScriptConfig script = part.parent.script();
            return compare(part.parent, scriptBranch(script, field, before, check), scriptBranch(script, field, after, check), check);
        }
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

    /** Строит минимальный JS-объект по выбранному пути с исходным объявлением и публикацией в window. */
    private static Node scriptBranch(JavaScriptConfig script, ComparedNode field, Node value, Runnable check) {
        for (ComparedNode part = field; !part.isEmbeddedRoot(); part = part.parent) {
            check.run();
            List<Node> children = value == null ? List.of() : part.key == null ? List.of(value) : List.of(part.key, value);
            value = part.parent.reference.withChildren(children);
        }
        return value == null ? null : Node.literal(script.replaceRoot(value, check));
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
