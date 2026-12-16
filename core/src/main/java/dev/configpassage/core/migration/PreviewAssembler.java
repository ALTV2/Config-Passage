package dev.configpassage.core.migration;

import dev.configpassage.core.enums.AdditionMode;
import dev.configpassage.core.enums.ArrayRemoval;
import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Fragment;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Состояние одного расчёта полного предпросмотра. Два параллельных расчёта одного плана
 * не делят между собой промежуточные значения, счётчик решений и фрагменты ручного ввода.
 */
final class PreviewAssembler {
    private final Map<String, Fragment> fragments = new HashMap<>();
    private final boolean reorder;
    private final String placeholder;
    private final Runnable check;
    private int unresolved;

    /** Фиксирует порядок и проверку отмены на время сборки одного документа. */
    PreviewAssembler(boolean reorder, String placeholder, Runnable check) {
        this.reorder = reorder;
        this.placeholder = placeholder;
        this.check = check;
    }

    /** Переводит адреса строк в исходные координаты цели. Нельзя подменить скрытый путь или целый файл. */
    Map<String, Node> replacements(ExistingValues existing, Map<String, Decision> edits) {
        if (edits.isEmpty()) return Map.of();
        Map<String, Node> replacements = new HashMap<>();
        edits.forEach((path, decision) -> {
            check.run();
            ExistingValue field = existing.get(path);
            if (field == null || path.equals("$"))
                throw new IllegalArgumentException("Значение недоступно для правки: " + path);
            replacements.put(field.targetPath(), field.replace(decision, check));
        });
        return replacements;
    }

    /**
     * Собирает документ снизу вверх. При замене видимой ветки её дочерние решения не участвуют
     * в расчёте. Тот же обход выравнивает введённый вручную фрагмент без повторной сериализации.
     */
    private Node assemble(PlanIndex plan, Map<String, Decision> decisions, Map<String, Node> replacements) {
        Map<ComparedNode, Node> values = new IdentityHashMap<>();
        boolean copy = plan.inheritsReference();
        for (ComparedNode node : plan.activeNodes(replacements.keySet(), check)) {
            check.run();
            Node replacement = replacements.get(node.path);
            if (plan.decision(node.path) == node) values.put(node, chosen(node, decisions.get(node.path), copy));
            else if (replacement != null) values.put(node, place(node.reference, replacement));
            else values.put(node, node.assemble(values, reorder, copy, check));
        }
        return values.get(plan.root());
    }

    /**
     * Без решения сохраняет элемент цели и не добавляет новый узел. В режиме копии все поля
     * изначально взяты из эталона. Отсутствие узла отличается от значения YAML null.
     */
    private Node chosen(ComparedNode node, Decision decision, boolean copy) {
        if (decision == null) {
            if (!copy) unresolved++;
            return copy ? node.reference : node.target;
        }

        Node value = resolve(node, decision, placeholder, check);
        if (decision.choice() == Choice.CUSTOM || decision.choice() == Choice.PLACEHOLDER) {
            value = place(node.reference, value);
            fragments.put(node.path, ChangeDetails.fragment(node, value, check));
        }
        return value;
    }

    /**
     * Пользователь вводит самостоятельный фрагмент без внешнего отступа. Для совместимых структур
     * сразу применяем и внутреннее оформление, не добавляя и не удаляя ничего из ручного ввода.
     */
    private Node place(Node source, Node input) {
        if (!reorder) return input;
        Node value = input.atPositionOf(source);
        if (source.kind != input.kind || source.children().isEmpty() && !source.isLiteralString()) return value;

        ComparedNode root = ComparedNode.root(source, value);
        // При выравнивании ручного ввода любое различие структуры должно остановить перенос оформления.
        PlanIndex layout = new PlanIndex(root, AdditionMode.BLOCKS, ArrayRemoval.CONFIRM,
                placeholder, new ExistingValues(Set.of()), check);
        if (!layout.changes().isEmpty() || layout.hasAutomaticChanges(false) || !layout.hasAutomaticChanges(true))
            return value;

        return assemble(layout, Map.of(), Map.of());
    }

    /** Проверяет тип решения и исключает элемент из списка только по явной команде удаления. */
    static Node resolve(ComparedNode node, Decision decision, String placeholder, Runnable check) {
        if (node.isRemoval()) {
            return switch (decision.choice()) {
                case KEEP -> node.target;
                case DELETE -> null;
                default -> throw new IllegalArgumentException(node.path + " · выберите «Оставить» или «Удалить»");
            };
        }
        if (decision.literalText() && (decision.choice() != Choice.CUSTOM || !node.reference.isLiteralString()))
            throw new IllegalArgumentException(node.path + " · текст можно ввести только для литеральной строки");
        return switch (decision.choice()) {
            case REFERENCE -> node.reference;
            case SKIP -> null;
            case PLACEHOLDER -> Node.string(placeholder);
            case CUSTOM -> decision.literalText() ? Node.literal(decision.yaml())
                    : MigrationPlan.parseCustom(node.path, decision.yaml(), check);
            case KEEP, DELETE -> throw new IllegalArgumentException(node.path + " · ожидается решение по добавлению");
        };
    }

    /** Возвращает текст с оформлением цели и неизменяемые фрагменты для списка решений. */
    Preview preview(PlanIndex plan, YamlLayout target, Map<String, Decision> decisions, Map<String, Node> replacements) {
        Node value = assemble(plan, decisions, replacements);
        boolean skipped = value == null && plan.root().reference != null;
        // У пропущенной копии нет даже заголовка. Комментарии прежнего пустого файла остаются на месте.
        String text = skipped && target.root() != null ? "" : target.replaceRoot(value, check, !reorder);
        return new Preview(text, unresolved, Map.copyOf(fragments), skipped);
    }
}
