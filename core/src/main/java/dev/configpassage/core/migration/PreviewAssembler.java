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

    /** Собирает родительскую коллекцию или вложенный литерал после расчёта всех его детей. */
    void assemble(ComparedNode node) {
        values.put(node, node.assemble(values, reorder, check));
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
