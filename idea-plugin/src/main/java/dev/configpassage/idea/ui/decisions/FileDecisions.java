package dev.configpassage.idea.ui.decisions;

import dev.configpassage.core.migration.MigrationPlan.Change;
import dev.configpassage.core.migration.MigrationPlan.Decision;
import java.util.ArrayList;
import java.util.List;

/**
 * Связывает вкладки одного файла по пути параметра в эталоне. Индексы элемента в разных целях могут
 * различаться, например после перестановки списка. Уже заполненные цели сохраняют собственные решения.
 */
public final class FileDecisions {
    private final List<DecisionPanel> targets = new ArrayList<>();

    /** Добавляет вкладку на время просмотра текущего файла. */
    void add(DecisionPanel target) { targets.add(target); }

    /** Проверяет, ждёт ли хотя бы одна вкладка решения по выделенному параметру. */
    boolean hasUnresolved(Change source) {
        return source != null && !source.removal()
                && targets.stream().anyMatch(target -> target.unresolved(source.referencePath()) != null);
    }

    /** Передаёт подтверждённое значение только вкладкам, на которых этот узел всё ещё не заполнен. */
    void apply(Change source, Decision decision) {
        for (DecisionPanel target : targets) {
            Change pending = target.unresolved(source.referencePath());
            if (pending != null) target.choose(pending, decision);
        }
    }
}
