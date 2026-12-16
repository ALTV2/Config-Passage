package dev.configpassage.core.migration;

import dev.configpassage.core.migration.MigrationPlan.ChangeDiff;
import dev.configpassage.core.migration.MigrationPlan.ListItemDiff;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import dev.configpassage.core.yaml.embedded.JavaScriptConfig;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Готовит две стороны локального diff по настоящим узлам YAML, включая списки и встроенные документы. */
record BranchPreview(ComparedNode field, Node before, Node after) {
    /** Вложенный список показываем как группу, чтобы пользователь видел соседей выбранного элемента. */
    static BranchPreview of(ComparedNode node, Node value, boolean reorder, Runnable check) {
        if (node.nestedListAddition() || node.isRemoval() && node.parent.isListItem())
            return new BranchPreview(node.parent, node.parent.target, groupWithItem(node, value, reorder, check));
        return new BranchPreview(node, node.target, value);
    }

    /** {@return только изменяемая группа без соседних групп и внешних заголовков} */
    ListItemDiff listItem(Runnable check) {
        return new ListItemDiff(ChangeDetails.fragment(field, before, check).text(),
                ChangeDetails.fragment(field, after, check).text());
    }

    /** Меняет только выбранный элемент вложенной группы, сохраняя локальные значения и порядок соседей. */
    private static Node groupWithItem(ComparedNode item, Node value, boolean reorder, Runnable check) {
        if (value == item.target) return item.parent.target;
        List<Node> items = new ArrayList<>(item.parent.target.children());
        if (item.isRemoval()) items.remove(item.targetIndex);
        else items.add(reorder ? insertionPosition(item, items.size(), check) : items.size(), value);
        return item.parent.target.withChildren(items);
    }

    /** В режиме эталона границу вставки задаёт следующий сопоставленный сосед, в конце — предыдущий.
     * Остальные нерешённые добавления не занимают позиции в этом локальном предпросмотре. */
    private static int insertionPosition(ComparedNode item, int fallback, Runnable check) {
        int position = fallback;
        boolean found = false;
        for (ComparedNode sibling : item.parent.referenceOrder()) {
            check.run();
            if (sibling == item) found = true;
            if (sibling.targetIndex < 0) continue;
            if (found) return sibling.targetIndex;
            position = sibling.targetIndex + 1;
        }
        return position;
    }

    /** Выводит общие заголовки один раз и подставляет под них исходное и выбранное значения. */
    ChangeDiff diff(Runnable check) {
        ComparedNode part = field;
        while (part.parent != null && !part.isEmbeddedRoot()) part = part.parent;
        JavaScriptConfig script = part.isEmbeddedRoot() ? part.parent.script() : null;
        if (script != null) {
            return new BranchPreview(part.parent, scriptBranch(script, before, check),
                    scriptBranch(script, after, check)).diff(check);
        }
        StringBuilder prefix = new StringBuilder();
        int indent = 0;
        for (String header : headers(field, check)) {
            prefix.append(header.indent(indent));
            indent += 2;
        }

        Node parent = field.container();
        String left = YamlLayout.snippet(parent, before, field.referenceIndex, check);
        String right = YamlLayout.snippet(parent, after, field.referenceIndex, check);
        return new ChangeDiff(prefix + indent(left, indent), prefix + indent(right, indent));
    }

    /** Строит минимальный JS-объект по выбранному пути с исходным объявлением и публикацией в window. */
    private Node scriptBranch(JavaScriptConfig script, Node value, Runnable check) {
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
}
