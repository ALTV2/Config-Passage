package dev.configpassage.core.migration;

import dev.configpassage.core.enums.Choice;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import dev.configpassage.core.migration.MigrationPlan.Fragment;
import dev.configpassage.core.migration.MigrationPlan.Preview;
import dev.configpassage.core.yaml.YamlDocument.Node;
import dev.configpassage.core.yaml.YamlLayout;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Состояние одного расчёта полного предпросмотра. Два параллельных расчёта одного плана
 * не делят между собой промежуточные значения, счётчик решений и фрагменты ручного ввода.
 */
final class PreviewAssembler {
    private final Map<ComparedNode, Node> values = new IdentityHashMap<>();
    private final Map<String, Fragment> fragments = new HashMap<>();
    private final boolean reorder;
    private final Runnable check;
    private int unresolved;

    /** Фиксирует порядок и проверку отмены на время сборки одного документа. */
    PreviewAssembler(boolean reorder, Runnable check) {
        this.reorder = reorder;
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

    /** Явная замена ветки имеет приоритет над автоматической сборкой её дочерних полей. */
    void assemble(ComparedNode node, Node replacement) {
        values.put(node, replacement != null ? replacement : node.assemble(values, reorder, check));
    }

    /**
     * Учитывает добавление или переопределение поля новой копии. Java null означает отсутствие решения,
     * а YAML null представлен обычным узлом и должен попасть в результат.
     *
     * @param node параметр в сопоставленном дереве
     * @param decision явный выбор пользователя либо null для ещё не изменённой копии или нерешённой ветки
     * @param value вычисленное значение с учётом режима копирования
     */
    void addDecision(ComparedNode node, Decision decision, Node value) {
        if (value == null) {
            unresolved++;
            return;
        }

        values.put(node, value);
        if (decision != null && decision.choice() != Choice.REFERENCE)
            fragments.put(node.path, ChangeDetails.fragment(node, value, check));
    }

    /** Возвращает текст с оформлением цели и неизменяемые фрагменты для списка решений. */
    Preview finish(ComparedNode root, YamlLayout target) {
        String text = target.replaceRoot(values.get(root), check, true);
        return new Preview(text, unresolved, Map.copyOf(fragments));
    }
}
