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
    void assemble(ComparedNode node, Node replacement, boolean copy) {
        values.put(node, replacement != null ? replacement : node.assemble(values, reorder, copy, check));
    }

    /**
     * Пропущенный узел и незаполненное добавление не попадают в результат, но только второе ждёт решения.
     * YAML null представлен обычным узлом и сохраняется как значение.
     *
     * @param node параметр в сопоставленном дереве
     * @param decision явный выбор пользователя либо null для ещё не изменённой копии или нерешённой ветки
     * @param value вычисленное значение с учётом режима копирования
     */
    void addDecision(ComparedNode node, Decision decision, Node value) {
        if (value == null) {
            if (decision == null) unresolved++;
            return;
        }

        values.put(node, value);
        if (decision != null && decision.choice() != Choice.REFERENCE)
            fragments.put(node.path, ChangeDetails.fragment(node, value, check));
    }

    /** Возвращает текст с оформлением цели и неизменяемые фрагменты для списка решений. */
    Preview finish(ComparedNode root, YamlLayout target) {
        Node value = values.get(root);
        boolean skipped = value == null && root.reference != null && unresolved == 0;
        // У пропущенной копии нет даже заголовка. Комментарии прежнего пустого файла остаются на месте.
        String text = skipped && target.root() != null ? "" : target.replaceRoot(value, check, true);
        return new Preview(text, unresolved, Map.copyOf(fragments), skipped);
    }
}
